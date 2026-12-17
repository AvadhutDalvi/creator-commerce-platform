package com.creatorcommerce.platform.businessverification.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationV12MigrationTest {
    private static final String DATABASE = "business_verification_v12_test";
    private static final String BUSINESS_INDEX = "uq_va_business_active_profile";
    private static final String USER_INDEX = "uq_verification_applications_pending_user";
    private static final List<String> OPEN = List.of("DRAFT", "PENDING", "NEEDS_CHANGES");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE)
            .withUsername("v12_" + UUID.randomUUID().toString().replace("-", ""))
            .withPassword(UUID.randomUUID().toString());

    private final String schema = "v12_" + UUID.randomUUID().toString().replace("-", "");

    @BeforeAll
    static void verifyIsolatedContainer() throws SQLException {
        try (Connection connection = datasource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
            assertEquals(DATABASE, connection.getCatalog());
        }
    }

    private static DriverManagerDataSource datasource() {
        return new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(datasource()).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target(target).load();
    }

    private JdbcTemplate jdbc() {
        DriverManagerDataSource source = datasource();
        source.setSchema(schema);
        return new JdbcTemplate(source);
    }

    @Test
    void upgradesCleanV11AndPreservesPendingIndex() {
        flyway("11").migrate();
        JdbcTemplate db = jdbc();
        String pending = index(db, USER_INDEX);
        assertFalse(index(db, BUSINESS_INDEX).contains("NEEDS_CHANGES"));
        assertEquals(1, flyway("12").migrate().migrationsExecuted);
        assertEquals(pending, index(db, USER_INDEX));
        String updated = index(db, BUSINESS_INDEX);
        for (String status : OPEN) {
            assertTrue(updated.contains(status));
        }
        assertTrue(updated.contains("BUSINESS"));
        assertVersion12(db);
    }

    @Test
    void enforcesEveryOpenPairPerBusinessAndAllowsSameRowTransitions() {
        flyway("12").migrate();
        JdbcTemplate db = jdbc();
        for (String first : OPEN) {
            Business business = business(db);
            UUID original = insert(db, business, first, null);
            for (String second : OPEN) {
                DuplicateKeyException error = assertThrows(DuplicateKeyException.class,
                        () -> insert(db, business, second, null), first + " then " + second);
                assertEquals("23505", assertInstanceOf(SQLException.class, error.getMostSpecificCause()).getSQLState());
            }
            assertEquals(1, db.update("""
                    UPDATE verification_applications SET status = 'PENDING', submitted_at = now()
                    WHERE id = ?
                    """, original));
            assertEquals(1, db.update("""
                    UPDATE verification_applications SET status = 'NEEDS_CHANGES', reviewed_at = now()
                    WHERE id = ?
                    """, original));
            assertEquals(1, db.update("""
                    UPDATE verification_applications SET status = 'PENDING', submitted_at = now(), reviewed_at = NULL
                    WHERE id = ?
                    """, original));
        }
    }

    @Test
    void preservesLegacyRejectionAndCreatorPendingUniqueness() {
        flyway("11").migrate();
        JdbcTemplate db = jdbc();
        Business business = business(db);
        UUID rejected = insert(db, business, "REJECTED", null);
        UUID creator = user(db, "CREATOR");
        String creatorSql = """
                INSERT INTO verification_applications (user_id, account_type, status, submitted_at)
                VALUES (?, 'CREATOR', ?, now())
                """;
        db.update(creatorSql, creator, "PENDING");
        flyway("12").migrate();
        UUID draft = insert(db, business, "DRAFT", rejected);
        assertEquals(rejected, db.queryForObject(
                "SELECT previous_application_id FROM verification_applications WHERE id = ?", UUID.class, draft));
        assertNull(db.queryForObject(
                "SELECT checklist_version_id FROM verification_applications WHERE id = ?", UUID.class, rejected));
        db.update(creatorSql, creator, "NEEDS_CHANGES");
        db.update(creatorSql, creator, "NEEDS_CHANGES");
        DuplicateKeyException error = assertThrows(DuplicateKeyException.class,
                () -> db.update(creatorSql, creator, "PENDING"));
        assertTrue(error.getMostSpecificCause().getMessage().contains(USER_INDEX));
    }

    @Test
    void abortsBeforeChangingHistoryOrIndexesAndRetriesWithoutRepairAfterManualResolution() {
        flyway("11").migrate();
        JdbcTemplate db = jdbc();
        UUID reviewer = user(db, "ADMIN");
        List<Business> profiles = List.of(business(db), business(db), business(db));
        List<UUID> originals = profiles.stream().map(p -> insert(db, p, "NEEDS_CHANGES", null)).toList();
        UUID draft = insert(db, profiles.get(0), "DRAFT", originals.get(0));
        UUID pending = insert(db, profiles.get(1), "PENDING", originals.get(1));
        UUID correction = insert(db, profiles.get(2), "NEEDS_CHANGES", originals.get(2));
        db.update("""
                INSERT INTO verification_documents
                    (verification_application_id, document_type, file_name, object_key, content_type, size_bytes)
                VALUES (?, 'TEST', 'fixture.pdf', 'fixture', 'application/pdf', 100)
                """, originals.getFirst());
        db.update("""
                INSERT INTO verification_decisions (verification_application_id, reviewed_by_user_id, decision)
                VALUES (?, ?, 'NEEDS_CHANGES')
                """, originals.getFirst(), reviewer);

        var before = history(db);
        String oldBusinessIndex = index(db, BUSINESS_INDEX);
        String pendingIndex = index(db, USER_INDEX);
        FlywayException failure = assertThrows(FlywayException.class, () -> flyway("12").migrate());
        StringBuilder diagnostic = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            diagnostic.append(cause.getMessage());
        }
        String message = diagnostic.toString();
        assertTrue(message.contains("V12 stopped: conflicting open applications for 3"));
        profiles.forEach(p -> assertTrue(message.contains(p.profile().toString())));
        originals.forEach(id -> assertTrue(message.contains(id + " [NEEDS_CHANGES]")));
        assertTrue(message.contains(draft + " [DRAFT]"));
        assertTrue(message.contains(pending + " [PENDING]"));
        assertTrue(message.contains(correction + " [NEEDS_CHANGES]"));

        JdbcTemplate after = jdbc();
        assertEquals(before, history(after));
        assertEquals(oldBusinessIndex, index(after, BUSINESS_INDEX));
        assertEquals(pendingIndex, index(after, USER_INDEX));
        assertEquals(0, after.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '12' OR NOT success", Integer.class));
        assertEquals("11", flyway("12").info().current().getVersion().getVersion());
        assertEquals("12", flyway("12").info().pending()[0].getVersion().getVersion());

        // Simulate explicit operator decisions in this isolated fixture only, outside Flyway.
        // There is no automatic reconciliation policy in the migration.
        for (UUID id : originals) {
            assertEquals(1, after.update("""
                    UPDATE verification_applications SET status = 'REJECTED', reviewed_at = now()
                    WHERE id = ? AND status = 'NEEDS_CHANGES'
                    """, id));
        }
        var manuallyResolved = history(after);
        assertEquals(1, flyway("12").migrate().migrationsExecuted);
        assertVersion12(after);
        assertEquals(manuallyResolved, history(after));
        assertEquals(pendingIndex, index(after, USER_INDEX));
        assertTrue(index(after, BUSINESS_INDEX).contains("NEEDS_CHANGES"));
        assertThrows(DuplicateKeyException.class, () -> insert(after, profiles.get(2), "DRAFT", null));
        assertEquals(0, flyway("12").migrate().migrationsExecuted);
    }

    private static void assertVersion12(JdbcTemplate db) {
        assertEquals(1, db.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '12' AND success", Integer.class));
    }

    private static String index(JdbcTemplate db, String name) {
        return db.queryForObject("""
                SELECT pg_get_indexdef(indexrelid) FROM pg_index
                WHERE indexrelid = to_regclass(?) AND indisunique AND indisvalid AND indisready
                """, String.class, name);
    }

    private static List<List<Map<String, Object>>> history(JdbcTemplate db) {
        return List.of(db.queryForList("SELECT * FROM verification_applications ORDER BY id"),
                db.queryForList("SELECT * FROM verification_documents ORDER BY id"),
                db.queryForList("SELECT * FROM verification_decisions ORDER BY id"));
    }

    private record Business(UUID owner, UUID profile) {}

    private static Business business(JdbcTemplate db) {
        UUID owner = user(db, "BUSINESS_OWNER");
        UUID profile = UUID.randomUUID();
        db.update("INSERT INTO business_profiles (id, user_id, business_name) VALUES (?, ?, 'Fixture')", profile, owner);
        return new Business(owner, profile);
    }

    private static UUID user(JdbcTemplate db, String role) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO users (id, full_name, email, password_hash, role)
                VALUES (?, 'Fixture', ?, 'unused', ?)
                """, id, id + "@example.test", role);
        return id;
    }

    private static UUID insert(JdbcTemplate db, Business business, String status, UUID previous) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO verification_applications
                    (id, user_id, business_profile_id, account_type, status, previous_application_id, submitted_at)
                VALUES (?, ?, ?, 'BUSINESS', ?, ?, CASE WHEN ? = 'DRAFT' THEN NULL ELSE now() END)
                """, id, business.owner(), business.profile(), status, previous, status);
        return id;
    }
}
