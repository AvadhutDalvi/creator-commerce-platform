package com.creatorcommerce.platform.businessverification.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminVerificationDecisionPostgresIntegrationTest extends DecisionFixture {
    @ParameterizedTest
    @ValueSource(booleans = {true,false})
    void atomicDecisionAndOwnerVisibility(boolean approved) throws Exception {
        String outcome = approved ? "APPROVED" : "REJECTED";
        String snapshot = "SELECT * FROM verification_submissions WHERE id=?";
        String documents = "SELECT * FROM verification_submission_documents WHERE submission_id=? ORDER BY id";
        var before = db.queryForMap(snapshot, submission);
        var evidence = db.queryForList(documents, submission);
        decide(admin, approved ? APPROVE : REJECT).andExpect(status().isCreated());
        assertCounts(1);
        assertEquals(before, db.queryForMap(snapshot, submission));
        assertEquals(evidence, db.queryForList(documents, submission));
        assertTrue(db.queryForObject("""
                SELECT d.decision = a.status AND d.decision = ? AND d.reviewed_by_user_id = ?
                   AND d.created_at = a.reviewed_at AND d.created_at = e.created_at
                   AND e.actor_user_id = d.reviewed_by_user_id AND e.action = 'ADMIN_VERIFICATION_' || d.decision
                   AND a.submitted_at = s.submitted_at AND a.checklist_version_id = s.checklist_version_id
                   AND e.metadata = jsonb_build_object('applicationId',a.id,'submissionId',s.id,'submissionNumber',1,
                        'previousStatus','PENDING','resultingStatus',d.decision)
                FROM verification_decisions d JOIN verification_applications a ON d.verification_application_id=a.id
                JOIN verification_submissions s ON s.id=d.submission_id
                JOIN audit_events e ON e.entity_id=d.id AND e.entity_type='VERIFICATION_DECISION'
                WHERE s.id=?
                """, Boolean.class, outcome, admin.getId(), submission));
        mvc.perform(get(ROOT + app).header("Authorization", auth(admin))).andExpect(status().isNotFound());
        for (String route : new String[]{"/current", "/applications"}) {
            boolean current = route.equals("/current");
            String path = current ? "$.data.application" : "$.data[0]";
            var response = mvc.perform(get(OWNER + route).header("Authorization", auth(owner)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(path + ".status").value(outcome))
                    .andExpect(jsonPath(path + ".reviewedAt").isNotEmpty())
                    .andExpect(jsonPath(path + ".submittedAt").isNotEmpty())
                    .andExpect(jsonPath(path + ".decisions[0].submissionId").value(submission.toString()))
                    .andExpect(jsonPath(path + ".decisions[0].submissionNumber").value(1))
                    .andExpect(jsonPath(path + ".decisions[0].decision").value(outcome))
                    .andExpect(jsonPath(path + ".decisions[0].createdAt").isNotEmpty());
            if (!approved) response.andExpect(jsonPath(path + ".decisions[0].remarks").value("Please replace GST"));
            if (current) response.andExpect(jsonPath("$.data.verified").value(approved))
                    .andExpect(jsonPath("$.data.hasActiveApplication").value(false))
                    .andExpect(jsonPath("$.data.canCreateDraft").value(!approved));
            assertFalse(response.andReturn().getResponse().getContentAsString().contains(admin.getId().toString()));
        }
        if (approved) {
            mvc.perform(post(OWNER + "/applications").header("Authorization", auth(owner))).andExpect(status().isConflict());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"verification_decisions", "verification_applications", "audit_events"})
    void failureAtEachWriteRollsEverythingBack(String table) throws Exception {
        String operation = table.equals("verification_applications") ? "UPDATE" : "INSERT";
        db.execute("""
                CREATE FUNCTION reject_write() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'fixture database detail' USING ERRCODE='23505', CONSTRAINT='unrelated'; END $$
                """);
        db.execute("CREATE TRIGGER reject_write BEFORE " + operation + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION reject_write()");
        try {
            var response = decide(admin, REJECT).andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.success").value(false)).andReturn().getResponse().getContentAsString();
            assertFalse(response.contains("fixture database detail"));
            assertCounts(0);
            assertTrue(db.queryForObject("""
                    SELECT status='PENDING' AND reviewed_at IS NULL FROM verification_applications WHERE id=?
                    """, Boolean.class, app));
        } finally {
            db.execute("DROP TRIGGER reject_write ON " + table);
            db.execute("DROP FUNCTION reject_write()");
        }
    }

    @Test
    void legacyHistoryKeepsNullAttributionAndBreaksTimestampTiesById() throws Exception {
        db.update("""
                WITH legacy AS (
                    INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,submitted_at,created_at)
                    SELECT user_id,business_profile_id,'BUSINESS','REJECTED',now(),now()-interval '1 day'
                    FROM verification_applications WHERE id=? RETURNING id)
                INSERT INTO verification_decisions(verification_application_id,reviewed_by_user_id,decision,remarks,created_at,id)
                SELECT legacy.id,?,'REJECTED',n::text,now(),('00000000-0000-0000-0000-00000000000'||n)::uuid
                FROM legacy CROSS JOIN unnest(ARRAY[2,1]) AS n
                """, app, admin.getId());
        mvc.perform(get(OWNER + "/applications").header("Authorization", auth(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[1].decisions[0].remarks").value("1"))
                .andExpect(jsonPath("$.data[1].decisions[1].remarks").value("2"))
                .andExpect(jsonPath("$.data[1].decisions[0].submissionId").isEmpty())
                .andExpect(jsonPath("$.data[1].decisions[0].submissionNumber").isEmpty());
    }

    @Test
    void staleTimestampExcluded() throws Exception {
        db.update("UPDATE verification_applications SET submitted_at=submitted_at+interval '1 second' WHERE id=?", app);
        decide(admin, APPROVE).andExpect(status().isConflict());
        assertCounts(0);
    }
}
