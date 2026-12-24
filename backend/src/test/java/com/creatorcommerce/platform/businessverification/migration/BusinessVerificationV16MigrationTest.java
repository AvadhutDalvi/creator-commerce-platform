package com.creatorcommerce.platform.businessverification.migration;

import com.creatorcommerce.platform.businessverification.service.DecisionFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BusinessVerificationV16MigrationTest extends DecisionFixture {
    @Autowired Flyway flyway;

    @Test
    void freshSchemaAndUpgradePreserveHistoricalRows() {
        flyway.validate();
        assertEquals("17", flyway.info().current().getVersion().getVersion());
        assertTrue(java.util.Arrays.stream(flyway.info().applied())
                .anyMatch(migration -> "16".equals(migration.getVersion().getVersion())));
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        String schema = "history_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(source).schemas(schema).target("15").load().migrate();
        source.setSchema(schema);
        var old = new JdbcTemplate(source);
        old.execute("""
                INSERT INTO users(full_name,email,password_hash,role)
                SELECT role,role || '@example.test','unused',role
                FROM unnest(ARRAY['ADMIN','CREATOR','BUSINESS_OWNER']) AS role;
                INSERT INTO business_profiles(user_id,business_name) SELECT id,'Legacy' FROM users WHERE role='BUSINESS_OWNER';
                INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,submitted_at)
                SELECT user_id,id,'BUSINESS',state,now() FROM business_profiles CROSS JOIN
                  unnest(ARRAY['PENDING','REJECTED']) AS state;
                INSERT INTO verification_applications(user_id,account_type,status,submitted_at)
                SELECT id,'CREATOR','APPROVED',now() FROM users WHERE role='CREATOR';
                INSERT INTO verification_decisions(verification_application_id,reviewed_by_user_id,decision,remarks)
                SELECT a.id,u.id,a.status,'Legacy' FROM verification_applications a, users u
                WHERE u.role='ADMIN' AND a.status <> 'PENDING'
                """);
        String history = "SELECT id,verification_application_id,reviewed_by_user_id,decision,remarks,created_at "
                + "FROM verification_decisions ORDER BY id";
        var decisions = old.queryForList(history);
        var applications = old.queryForList("SELECT * FROM verification_applications ORDER BY id");
        assertEquals(2, decisions.size());
        assertEquals(3, applications.size());
        Flyway.configure().dataSource(source).schemas(schema).target("16").load().migrate();
        assertEquals(decisions, old.queryForList(history));
        assertEquals(applications, old.queryForList("SELECT * FROM verification_applications ORDER BY id"));
        assertEquals(0, old.queryForObject("SELECT count(submission_id) FROM verification_decisions", Integer.class));
        assertEquals(0, old.queryForObject("SELECT count(*) FROM verification_submissions", Integer.class));
    }

    private void insert(UUID round, UUID reviewer, String outcome) {
        db.update("""
                INSERT INTO verification_decisions(verification_application_id,submission_id,reviewed_by_user_id,decision)
                VALUES (?,?,?,?)
                """, app, round, reviewer, outcome);
    }

    // Catch statement failures inside the transaction, before the deferred consistency check can run.
    private void rejectedAtInsert(UUID round, UUID reviewer, String outcome, String reason) {
        tx.executeWithoutResult(status -> {
            var failure = assertThrows(DataIntegrityViolationException.class, () -> insert(round, reviewer, outcome));
            assertTrue(failure.getMostSpecificCause().getMessage().contains(reason));
            status.setRollbackOnly();
        });
    }

    @Test
    void scopeReviewerOutcomeAndDuplicateEnforcedBeforeCommit() throws Exception {
        UUID other = submission;
        super.prepare();
        rejectedAtInsert(other, admin.getId(), "APPROVED", "Ineligible submission");
        rejectedAtInsert(null, admin.getId(), "APPROVED", "Missing submission attribution");
        rejectedAtInsert(submission, owner.getId(), "APPROVED", "Ineligible reviewer");
        rejectedAtInsert(submission, admin.getId(), "NEEDS_CHANGES", "chk_vd_managed");
        rejectedAtInsert(submission, admin.getId(), "REJECTED", "chk_vd_managed");
        tx.executeWithoutResult(status -> {
            insert(submission, admin.getId(), "APPROVED");
            rejectedAtInsert(submission, admin.getId(), "APPROVED", "uq_vd_submission");
            status.setRollbackOnly();
        });
        db.update("UPDATE users SET is_active=false WHERE id=?", admin.getId());
        rejectedAtInsert(submission, admin.getId(), "APPROVED", "Ineligible reviewer");
        assertCounts(0);
    }

    @Test
    void deferredConsistencyAndPermanentImmutability() {
        assertThrows(DataIntegrityViolationException.class, () -> insert(submission, admin.getId(), "APPROVED"));
        tx.executeWithoutResult(status -> {
            insert(submission, admin.getId(), "APPROVED");
            db.update("UPDATE verification_applications SET status='APPROVED',reviewed_at=now() WHERE id=?", app);
        });
        for (String change : new String[]{"submission_id=NULL", "id=gen_random_uuid()", "remarks='changed'",
                "reviewed_by_user_id=gen_random_uuid()", "decision='REJECTED'", "created_at=now()",
                "verification_application_id=gen_random_uuid()"}) {
            assertThrows(DataIntegrityViolationException.class, () ->
                    db.update("UPDATE verification_decisions SET " + change + " WHERE submission_id=?", submission));
        }
        assertThrows(DataIntegrityViolationException.class, () ->
                db.update("DELETE FROM verification_decisions WHERE submission_id=?", submission));
        for (String change : new String[]{"status='REJECTED'", "reviewed_at=NULL", "submitted_at=now()", "checklist_version_id=NULL"}) {
            assertThrows(DataIntegrityViolationException.class, () ->
                    db.update("UPDATE verification_applications SET " + change + " WHERE id=?", app));
        }
        assertThrows(DataIntegrityViolationException.class, () ->
                db.update("DELETE FROM verification_submission_documents WHERE submission_id=?", submission));
    }
}
