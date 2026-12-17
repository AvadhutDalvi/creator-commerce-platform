package com.creatorcommerce.platform.businessverification.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationV13MigrationTest {
    private static final String DATABASE = "verification_v13_test";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE)
            .withPassword(UUID.randomUUID().toString());

    private final String schema = "v13_" + UUID.randomUUID().toString().replace("-", "");

    private static DriverManagerDataSource datasource() {
        return new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    @BeforeAll
    static void isolatedPostgres() throws SQLException {
        try (var connection = datasource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
            assertEquals(DATABASE, connection.getCatalog());
        }
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(datasource()).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target(target).load();
    }

    private JdbcTemplate jdbc() {
        var source = datasource();
        source.setSchema(schema);
        return new JdbcTemplate(source);
    }

    private void assertCatalog(JdbcTemplate db) {
        assertEquals(1, db.queryForObject("SELECT count(*) FROM verification_checklist_versions", Integer.class));
        assertEquals("ACTIVE", db.queryForObject("""
                SELECT status FROM verification_checklist_versions
                WHERE version_number = 1 AND activated_at IS NOT NULL
                """, String.class));
        assertEquals(List.of("1:BUSINESS_CERTIFICATE:true", "2:GST_CERTIFICATE:true", "3:UDYAM_CERTIFICATE:false"),
                db.queryForList("""
                        SELECT display_order || ':' || document_type || ':' || is_required::text
                        FROM verification_checklist_items ORDER BY display_order
                        """, String.class));
    }

    @Test
    void cleanInstallSeedsExactlyOneImmutableCatalog() {
        flyway("13").migrate();
        JdbcTemplate db = jdbc();
        assertCatalog(db);
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE verification_checklist_items SET is_required = NOT is_required"));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE verification_checklist_versions SET title = 'Change'"));
        assertEquals(0, flyway("13").migrate().migrationsExecuted);
        assertCatalog(db);
    }

    @Test
    void upgradesV12WithoutBackfillingLegacyApplications() {
        flyway("12").migrate();
        JdbcTemplate db = jdbc();
        UUID id = historicalApplication(db, null);
        var before = db.queryForMap("SELECT * FROM verification_applications WHERE id = ?", id);
        assertEquals(1, flyway("13").migrate().migrationsExecuted);
        assertCatalog(db);
        assertEquals(before, db.queryForMap("SELECT * FROM verification_applications WHERE id = ?", id));
    }

    @Test
    void unexpectedVersionPreservesHistoryAndLeavesMigrationPending() {
        flyway("12").migrate();
        JdbcTemplate db = jdbc();
        UUID id = initialDraft(db);
        db.update("""
                INSERT INTO verification_checklist_items
                    (checklist_version_id, document_type, display_name, is_required, display_order)
                VALUES (?, 'LEGACY', 'Earlier document', true, 1)
                """, id);
        activate(db, id);
        historicalApplication(db, id);
        var before = snapshot(db);
        assertFailsWithoutChanges(before);
        db.update("UPDATE verification_checklist_versions SET status = 'RETIRED', retired_at = now()");
        assertFailsWithoutChanges(snapshot(db));
    }

    @Test
    void retryAdoptsOnlyExactActiveConfigurationWithoutDuplicatingOrRepinning() {
        flyway("12").migrate();
        JdbcTemplate db = jdbc();
        UUID id = initialDraft(db);
        assertFailsWithoutChanges(snapshot(db));

        // An operator completes the existing draft in this disposable fixture only.
        db.update("""
                INSERT INTO verification_checklist_items
                    (checklist_version_id, document_type, display_name, description, is_required, display_order)
                VALUES (?, 'BUSINESS_CERTIFICATE', 'Business Certificate', 'Business certificate for manual review.', true, 1),
                       (?, 'GST_CERTIFICATE', 'GST Certificate', 'Required by platform policy for every business.', true, 2),
                       (?, 'UDYAM_CERTIFICATE', 'Udyam Certificate', 'Optional evidence of Udyam registration.', false, 3)
                """, id, id, id);
        activate(db, id);
        historicalApplication(db, id);
        var before = snapshot(db);
        assertEquals(1, flyway("13").migrate().migrationsExecuted);
        assertEquals(before, snapshot(jdbc()));
        assertCatalog(db);
        assertEquals(0, flyway("13").migrate().migrationsExecuted);
    }

    private void assertFailsWithoutChanges(List<?> before) {
        FlywayException failure = assertThrows(FlywayException.class, () -> flyway("13").migrate());
        assertTrue(failure.getMessage().contains("V13 stopped"));
        assertEquals(before, snapshot(jdbc()));
        assertEquals("12", flyway("13").info().current().getVersion().getVersion());
        assertEquals("13", flyway("13").info().pending()[0].getVersion().getVersion());
        assertEquals(0, jdbc().queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '13' OR NOT success", Integer.class));
    }

    private List<?> snapshot(JdbcTemplate db) {
        return List.of(db.queryForList("SELECT * FROM verification_checklist_versions ORDER BY id"),
                db.queryForList("SELECT * FROM verification_checklist_items ORDER BY id"),
                db.queryForList("SELECT * FROM verification_applications ORDER BY id"));
    }

    private UUID initialDraft(JdbcTemplate db) {
        return db.queryForObject("""
                INSERT INTO verification_checklist_versions (version_number, title, description)
                VALUES (1, 'Business Verification Requirements', 'Platform requirements for manual business verification.')
                RETURNING id
                """, UUID.class);
    }

    private void activate(JdbcTemplate db, UUID id) {
        db.update("UPDATE verification_checklist_versions SET status = 'ACTIVE', activated_at = now() WHERE id = ?", id);
    }

    private UUID historicalApplication(JdbcTemplate db, UUID versionId) {
        return db.queryForObject("""
                WITH owner_row AS (
                    INSERT INTO users (full_name, email, password_hash, role)
                    VALUES ('Fixture', 'owner@example.test', 'unused', 'BUSINESS_OWNER') RETURNING id
                ), profile AS (
                    INSERT INTO business_profiles (user_id, business_name)
                    SELECT id, 'Fixture' FROM owner_row RETURNING id, user_id
                )
                INSERT INTO verification_applications
                    (user_id, business_profile_id, account_type, checklist_version_id, status, submitted_at)
                SELECT user_id, id, 'BUSINESS', ?, 'REJECTED', now() FROM profile RETURNING id
                """, UUID.class, versionId);
    }
}
