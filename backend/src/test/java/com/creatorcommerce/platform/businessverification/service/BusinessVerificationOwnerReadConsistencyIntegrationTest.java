package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import jakarta.persistence.EntityManager;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BusinessVerificationOwnerReadConsistencyIntegrationTest extends DecisionFixture {
    private static final String CURRENT = "/current";
    private static final String HISTORY = "/applications";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired VerificationApplicationRepository applications;
    @Autowired EntityManager em;

    enum Pause {
        APPROVAL_CHECK("existsByBusinessProfileIdAndAccountTypeAndStatus"),
        OPEN_APPLICATION("findByBusinessProfileIdAndAccountTypeAndStatusIn"),
        HISTORY_LIST("findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc");

        final String method;

        Pause(String method) {
            this.method = method;
        }
    }

    @ParameterizedTest
    @CsvSource({"APPROVAL_CHECK,true", "APPROVAL_CHECK,false", "OPEN_APPLICATION,true",
            "OPEN_APPLICATION,false", "HISTORY_LIST,true", "HISTORY_LIST,false"})
    void decisionCommitsBetweenOwnerQueries(Pause pause, boolean approve) throws Exception {
        String route = pause == Pause.HISTORY_LIST ? HISTORY : CURRENT;
        if (pause == Pause.HISTORY_LIST) {
            addLegacyRejection();
        }
        JsonNode before = read(route);
        JsonNode pending = application(before);
        assertEquals(app.toString(), pending.path("id").asString());
        assertEquals("PENDING", pending.path("status").asString());
        assertTrue(pending.path("reviewedAt").isNull());
        assertTrue(pending.path("decisions").isEmpty());
        if (before.isArray()) {
            assertEquals(2, before.size());
            var legacy = before.get(1).path("decisions").get(0);
            assertEquals("Legacy rejection", legacy.path("remarks").asString());
            assertTrue(legacy.path("submissionId").isNull());
            assertTrue(legacy.path("submissionNumber").isNull());
        } else {
            assertFlags(before, "PENDING", false, true, false);
        }

        var reader = new AtomicReference<Thread>();
        var reached = new CompletableFuture<String>();
        var resume = new CountDownLatch(1);
        MethodInterceptor gate = invocation -> {
            Object result = invocation.proceed();
            if (Thread.currentThread() == reader.get() && invocation.getMethod().getName().equals(pause.method)) {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
                // Probe the service's actual JPA session after the real query, before the writer starts.
                String isolation = (String) em.createNativeQuery("select current_setting('transaction_isolation')")
                        .getSingleResult();
                assertTrue(reached.complete(isolation));
                assertTrue(resume.await(30, SECONDS), "Timed out waiting for administrator commit");
            }
            return result;
        };

        Advised proxy = (Advised) applications;
        proxy.addAdvice(0, gate);
        try (var pool = Executors.newFixedThreadPool(2)) {
            try {
                var inFlight = pool.submit(() -> {
                    reader.set(Thread.currentThread());
                    try {
                        return read(route);
                    } finally {
                        reached.completeExceptionally(new AssertionError("Owner request missed " + pause));
                    }
                });
                String isolation = reached.get(15, SECONDS);
                // Neither request has an outer test transaction. Observe the commit independently
                // while the first request still holds its snapshot.
                pool.submit(() -> {
                    commitDecision(approve);
                    return null;
                }).get(15, SECONDS);
                assertCounts(1);
                assertEquals(approve ? "APPROVED" : "REJECTED", db.queryForObject(
                        "SELECT status FROM verification_applications WHERE id=?", String.class, app));
                assertFalse(inFlight.isDone());
                resume.countDown();
                JsonNode during = inFlight.get(15, SECONDS);
                assertAll(
                        () -> assertEquals(before, during, "Owner response changed across the commit"),
                        () -> assertEquals("repeatable read", isolation));
            } finally {
                resume.countDown();
                pool.shutdownNow();
            }
        } finally {
            assertTrue(proxy.removeAdvice(gate));
        }
        JsonNode after = read(route);
        assertFinalState(after, approve);
        if (after.isArray()) {
            assertEquals(2, after.size());
            assertEquals(before.get(1), after.get(1));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void freshRequestsAndDraftEligibilityAfterCommit(boolean approve) throws Exception {
        commitDecision(approve);
        JsonNode current = read(CURRENT);
        JsonNode history = read(HISTORY);
        assertFinalState(current, approve);
        assertFinalState(history, approve);
        assertEquals(application(current), application(history));
        var draft = mvc.perform(post(OWNER + HISTORY).header("Authorization", auth(owner)));
        if (approve) {
            draft.andExpect(status().isConflict());
        } else {
            draft.andExpect(status().isCreated()).andExpect(jsonPath("$.data.previousApplicationId").value(app.toString()));
            assertEquals(application(current), read(HISTORY).get(1));
        }
    }

    private void commitDecision(boolean approve) throws Exception {
        decide(admin, approve ? APPROVE : REJECT).andExpect(status().isCreated());
    }

    private JsonNode read(String route) throws Exception {
        var response = mvc.perform(get(OWNER + route).header("Authorization", auth(owner)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return JSON.readTree(response.getContentAsByteArray()).path("data");
    }

    private JsonNode application(JsonNode data) {
        return data.isArray() ? data.get(0) : data.path("application");
    }

    private void assertFinalState(JsonNode data, boolean approve) {
        String outcome = approve ? "APPROVED" : "REJECTED";
        if (!data.isArray()) {
            assertFlags(data, outcome, approve, false, !approve);
        }
        var record = application(data);
        assertEquals(app.toString(), record.path("id").asString());
        assertEquals(outcome, record.path("status").asString());
        assertEquals(1, record.path("decisions").size());
        var decision = record.path("decisions").get(0);
        assertEquals(outcome, decision.path("decision").asString());
        assertEquals(submission.toString(), decision.path("submissionId").asString());
        assertEquals(1, decision.path("submissionNumber").asInt());
        assertEquals(OffsetDateTime.parse(record.path("reviewedAt").asString()).toInstant(),
                OffsetDateTime.parse(decision.path("createdAt").asString()).toInstant());
        if (!approve) {
            assertEquals("Please replace GST", decision.path("remarks").asString());
        }
    }

    private void assertFlags(JsonNode data, String status, boolean verified, boolean active, boolean eligible) {
        assertEquals(status, data.path("currentStatus").asString());
        assertEquals(verified, data.required("verified").asBoolean());
        assertEquals(active, data.required("hasActiveApplication").asBoolean());
        assertEquals(eligible, data.required("canCreateDraft").asBoolean());
    }

    private void addLegacyRejection() {
        db.update("""
                WITH legacy AS (
                    INSERT INTO verification_applications(user_id,business_profile_id,account_type,status,
                            submitted_at,reviewed_at,created_at)
                    SELECT user_id,business_profile_id,'BUSINESS','REJECTED',now()-interval '2 days',
                           now()-interval '1 day',now()-interval '3 days'
                    FROM verification_applications WHERE id=? RETURNING id)
                INSERT INTO verification_decisions(verification_application_id,reviewed_by_user_id,decision,remarks,created_at)
                SELECT id,?,'REJECTED','Legacy rejection',now()-interval '1 day' FROM legacy
                """, app, admin.getId());
    }
}
