package com.creatorcommerce.platform.businessverification.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class BusinessVerificationV15MigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("bv_submission").withPassword(UUID.randomUUID().toString());

    private final String schema = "bv_" + UUID.randomUUID().toString().replace("-", "");
    private final DriverManagerDataSource source = new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    private final JdbcTemplate db = new JdbcTemplate(source);

    private void migrate(String target) {
        Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target(target).load().migrate();
        source.setSchema(schema);
        assertEquals(17, db.queryForObject("SELECT current_setting('server_version_num')::int/10000", Integer.class));
    }

    private UUID draft() {
        return db.queryForObject("""
                WITH u AS (INSERT INTO users(full_name,email,password_hash,role)
                  VALUES ('Owner',?,'unused','BUSINESS_OWNER') RETURNING id),
                p AS (INSERT INTO business_profiles(user_id,business_name) SELECT id,'Test' FROM u RETURNING *)
                INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,checklist_version_id)
                SELECT user_id,p.id,'BUSINESS','DRAFT',v.id FROM p,verification_checklist_versions v
                WHERE v.status='ACTIVE' RETURNING id
                """, UUID.class, UUID.randomUUID()+"@example.test");
    }

    private UUID document(UUID app, String type) {
        return db.queryForObject("""
                INSERT INTO verification_documents(verification_application_id,document_type,file_name,object_key,
                     content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                     delivery_type,content_sha256)
                VALUES (?,?,'fixture.pdf',?,'application/pdf',42,'ACTIVE','CLOUDINARY',?,'image',
                        'authenticated',repeat('a',64)) RETURNING id
                """, UUID.class, app, type, UUID.randomUUID().toString(), UUID.randomUUID().toString());
    }

    private UUID start(UUID app) {
        return db.queryForObject("""
                INSERT INTO verification_submissions(verification_application_id,submission_number,
                         submitted_by_user_id,checklist_version_id,submitted_at)
                SELECT id,1,user_id,checklist_version_id,now() FROM verification_applications WHERE id=? RETURNING id
                """, UUID.class, app);
    }

    private void attach(UUID submission, UUID app, UUID doc) {
        db.update("""
                INSERT INTO verification_submission_documents(submission_id,verification_application_id,
                         verification_document_id,document_type)
                SELECT ?,?,id,document_type FROM verification_documents WHERE id=?
                """, submission, app, doc);
    }

    private void finish(UUID snapshot, UUID app) {
        db.update("UPDATE verification_submissions SET finalized=true WHERE id=?", snapshot);
        db.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", app);
        db.execute("SET CONSTRAINTS ALL IMMEDIATE");
    }

    private void transaction(Runnable work) {
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx -> work.run());
    }

    @Test
    void upgradeRetainsExistingDraftPendingAndEvidenceWithoutFabrication() {
        migrate("14");
        UUID first = draft();
        document(first, "GST_CERTIFICATE");
        UUID second = draft();
        db.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", second);
        var before = db.queryForList("SELECT * FROM verification_applications ORDER BY id");
        var docs = db.queryForList("SELECT * FROM verification_documents");
        migrate("15");
        assertEquals(before, db.queryForList("SELECT * FROM verification_applications ORDER BY id"));
        assertEquals(docs, db.queryForList("SELECT * FROM verification_documents"));
        db.update("UPDATE verification_applications SET status='PENDING',submitted_at=now() WHERE id=?", first);
        assertEquals(0, db.queryForObject("SELECT count(*) FROM verification_submissions", Integer.class));
    }

    @Test
    void incompleteOrForeignEvidenceAndDuplicateRoundsRollback() {
        migrate("15");
        UUID app = draft();
        UUID other = draft();
        UUID foreign = document(other, "GST_CERTIFICATE");
        UUID business = document(app, "BUSINESS_CERTIFICATE");
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> {
            start(app);
            start(app);
        }));
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> {
            start(app);
            db.execute("SET CONSTRAINTS ALL IMMEDIATE");
        }));
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> attach(start(app), app, foreign)));
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> attach(start(app), other, foreign)));
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> {
            UUID snapshot = start(app);
            attach(snapshot, app, business);
            finish(snapshot, app);
        }));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM verification_submissions", Integer.class));
        assertEquals("DRAFT", db.queryForObject("SELECT status FROM verification_applications WHERE id=?", String.class, app));
    }

    @Test
    void exactMembershipIsSealedEvenAfterLaterReplacement() {
        migrate("15");
        UUID app = draft();
        UUID business = document(app, "BUSINESS_CERTIFICATE");
        UUID gst = document(app, "GST_CERTIFICATE");
        UUID optional = document(app, "UDYAM_CERTIFICATE");
        assertThrows(DataIntegrityViolationException.class, () -> transaction(() -> {
            var snapshot = start(app);
            attach(snapshot, app, business);
            attach(snapshot, app, gst);
            finish(snapshot, app);
        }));
        transaction(() -> {
            var snapshot = start(app);
            attach(snapshot, app, business);
            attach(snapshot, app, gst);
            attach(snapshot, app, optional);
            finish(snapshot, app);
        });
        var before = db.queryForList("SELECT * FROM verification_submission_documents ORDER BY id");
        var snapshot = db.queryForObject("SELECT id FROM verification_submissions", UUID.class);
        for (String sql : new String[]{
                "UPDATE verification_submissions SET finalized=false",
                "UPDATE verification_submissions SET submitted_at=now()",
                "DELETE FROM verification_submissions",
                "UPDATE verification_submission_documents SET document_type='GST_CERTIFICATE'",
                "DELETE FROM verification_submission_documents"}) {
            assertThrows(DataIntegrityViolationException.class, () -> db.update(sql));
        }
        // Simulate a future writable round using V14's existing draft-only guard in this isolated fixture.
        transaction(() -> {
            db.update("UPDATE verification_applications SET status='DRAFT',submitted_at=NULL WHERE id=?", app);
            db.update("UPDATE verification_documents SET document_status='REPLACED',replaced_at=now() WHERE id=?", gst);
            db.update("""
                    INSERT INTO verification_documents(verification_application_id,document_type,file_name,object_key,
                        content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                        delivery_type,content_sha256,replaces_document_id)
                    VALUES (?,'GST_CERTIFICATE','new.pdf','new_key','application/pdf',42,'ACTIVE','CLOUDINARY',
                           'new_asset','image','authenticated',repeat('b',64),?)
                    """, app, gst);
        });
        var denied = assertThrows(DataIntegrityViolationException.class, () -> attach(snapshot, app, gst));
        assertTrue(denied.getMostSpecificCause().getMessage().contains("Immutable submission evidence"));
        assertEquals(before, db.queryForList("SELECT * FROM verification_submission_documents ORDER BY id"));
    }
}
