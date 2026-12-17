package com.creatorcommerce.platform.businessverification.migration;

import org.flywaydb.core.Flyway;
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
class BusinessVerificationV14MigrationTest {
    private static final String DATABASE = "verification_v14_test";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE)
            .withPassword(UUID.randomUUID().toString());

    private final String schema = "v14_" + UUID.randomUUID().toString().replace("-", "");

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

    @Test
    void upgradePreservesDuplicateLegacyBusinessAndCreatorDocuments() {
        flyway("13").migrate();
        var db = jdbc();
        UUID app = draft(db);
        UUID creator = db.queryForObject("""
                WITH owner AS (
                    INSERT INTO users (full_name,email,password_hash,role)
                    VALUES ('Fixture','creator@example.test','unused','CREATOR') RETURNING id
                )
                INSERT INTO verification_applications (user_id,account_type,status,submitted_at)
                SELECT id,'CREATOR','PENDING',now() FROM owner RETURNING id
                """, UUID.class);
        for (UUID id : List.of(app, app, creator)) {
            db.update("""
                    INSERT INTO verification_documents
                        (verification_application_id,document_type,file_name,object_key,content_type,size_bytes)
                    VALUES (?, 'GST_CERTIFICATE','legacy.bin','same','application/octet-stream',9000000)
                    """, id);
        }
        String snapshot = """
                SELECT id,verification_application_id,document_type,file_name,object_key,content_type,size_bytes,uploaded_at
                FROM verification_documents ORDER BY id
                """;
        var before = db.queryForList(snapshot);
        assertEquals(1, flyway("14").migrate().migrationsExecuted);
        assertEquals(before, db.queryForList(snapshot));
        assertEquals(3, db.queryForObject("""
                SELECT count(*) FROM verification_documents WHERE document_status='LEGACY' AND storage_provider IS NULL
                """, Integer.class));
        assertThrows(DataIntegrityViolationException.class, () -> insert(db, creator, "GST_CERTIFICATE", 4, 1L));
        assertThrows(DataIntegrityViolationException.class, () -> insert(db, app, "GST_CERTIFICATE", 4, 1L));
        assertEquals(0, flyway("14").migrate().migrationsExecuted);
    }

    @Test
    void cleanInstallEnforcesManagedMetadataAndSizeBoundaries() {
        flyway("14").migrate();
        var db = jdbc();
        UUID app = draft(db);
        var invalidFields = java.util.Map.<Integer, Object>of(
                2, "https://example.invalid/file", 3, "application/octet-stream", 4, 5242881L, 5, "OTHER",
                6, " ", 7, "raw", 8, "upload", 9, "invalid");
        invalidFields.forEach((index, value) -> assertThrows(DataIntegrityViolationException.class,
                () -> insert(db, app, "GST_CERTIFICATE", index, value)));
        for (int index : List.of(5, 6, 7, 8, 9)) {
            assertThrows(DataIntegrityViolationException.class, () -> insert(db, app, "GST_CERTIFICATE", index, null));
        }
        assertThrows(DataIntegrityViolationException.class, () -> insert(db, app, "GST_CERTIFICATE", 4, 0L));
        assertThrows(DataIntegrityViolationException.class, () -> insert(db, app, "OTHER", 4, 1L));
        insert(db, app, "GST_CERTIFICATE", 4, 1L);
        insert(db, app, "UDYAM_CERTIFICATE", 4, 5242880L);
        assertThrows(DataIntegrityViolationException.class, () -> insert(db, app, "GST_CERTIFICATE", 4, 1L));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("DELETE FROM verification_documents"));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "UPDATE verification_documents SET document_status='REPLACED', replaced_at=now()"));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM verification_documents WHERE document_status='ACTIVE'",
                Integer.class));
    }

    private void insert(JdbcTemplate db, UUID app, String type, int index, Object value) {
        Object[] fields = {app, type, UUID.randomUUID().toString(), "application/pdf", 1L, "CLOUDINARY",
                UUID.randomUUID().toString(), "image", "authenticated", "a".repeat(64)};
        fields[index] = value;
        db.update("""
                INSERT INTO verification_documents (verification_application_id,document_type,file_name,object_key,
                    content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                    delivery_type,content_sha256)
                VALUES (?,?,'fixture.pdf',?,?,?,'ACTIVE',?,?,?,?,?)
                """, fields);
    }

    private UUID draft(JdbcTemplate db) {
        return db.queryForObject("""
                WITH owner AS (
                    INSERT INTO users (full_name,email,password_hash,role)
                    VALUES ('Fixture','owner@example.test','unused','BUSINESS_OWNER') RETURNING id
                ), profile AS (
                    INSERT INTO business_profiles (user_id,business_name) SELECT id,'Fixture' FROM owner RETURNING *
                )
                INSERT INTO verification_applications (user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,profile.id,'BUSINESS','DRAFT',v.id FROM profile,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class);
    }
}
