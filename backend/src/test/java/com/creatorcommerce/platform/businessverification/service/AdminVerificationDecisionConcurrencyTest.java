package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminVerificationDecisionConcurrencyTest extends DecisionFixture {
    // The transaction holding the row must observe the actual blocked PostgreSQL session before commit.
    private int compete(Runnable first, Callable<Integer> second) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = tx.execute(status -> {
                first.run();
                var future = pool.submit(second);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!db.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class)) {
                    if (future.isDone() || System.nanoTime() > deadline) fail("No lock contention observed");
                    db.execute("SELECT pg_stat_clear_snapshot()");
                }
                return future;
            });
            return waiting.get(15, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject", "conflicting"})
    void competingAdmins(String scenario) throws Exception {
        var other = user(UserRole.ADMIN);
        String first = scenario.equals("reject") ? REJECT : APPROVE;
        String second = scenario.equals("approve") ? APPROVE : REJECT;
        assertEquals(409, compete(() -> {
            try {
                decide(admin, first).andExpect(status().isCreated());
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }, () -> decide(other, second).andReturn().getResponse().getStatus()));
        assertCounts(1);
        assertTrue(db.queryForObject("""
                SELECT d.decision=a.status AND d.decision=? AND d.reviewed_by_user_id=?
                FROM verification_decisions d JOIN verification_applications a ON a.id=d.verification_application_id
                WHERE d.submission_id=?
                """, Boolean.class, first.equals(APPROVE) ? "APPROVED" : "REJECTED", admin.getId(), submission));
    }

    @ParameterizedTest
    @ValueSource(strings = {"role='CREATOR'", "is_active=false"})
    void accountChangeWins(String change) throws Exception {
        assertEquals(403, compete(() -> db.update("UPDATE users SET " + change + " WHERE id=?", admin.getId()),
                () -> decide(admin, APPROVE).andReturn().getResponse().getStatus()));
        assertCounts(0);
    }

    @Test
    void applicationChangeWins() throws Exception {
        assertEquals(409, compete(() -> db.update("""
                UPDATE verification_applications SET status='REJECTED',reviewed_at=now() WHERE id=?
                """, app), () -> decide(admin, APPROVE).andReturn().getResponse().getStatus()));
        assertCounts(0);
    }

    @Test
    void decisionCompletesDuringPrivateTransferAndRevalidationDeniesAccess() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(storage.openOriginal(any(), anyString())).thenAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(15, TimeUnit.SECONDS));
            return new ByteArrayInputStream(pdf);
        });
        var doc = db.queryForObject("""
                SELECT verification_document_id FROM verification_submission_documents WHERE submission_id=? LIMIT 1
                """, UUID.class, submission);
        String download = ROOT + app + "/submissions/" + submission + "/documents/" + doc + "/download";
        try (var pool = Executors.newFixedThreadPool(2)) {
            var waiting = pool.submit(() -> mvc.perform(get(download).header("Authorization", auth(admin)))
                    .andReturn().getResponse().getStatus());
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertEquals(201, pool.submit(() -> decide(admin, APPROVE).andReturn().getResponse().getStatus())
                        .get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertEquals(404, waiting.get(10, TimeUnit.SECONDS));
        }
        assertCounts(1);
    }

    @Test
    void repeatedDecisionAndReapplication() throws Exception {
        decide(admin, REJECT).andExpect(status().isCreated());
        decide(admin, REJECT).andExpect(status().isConflict());
        decide(admin, APPROVE).andExpect(status().isConflict());
        mvc.perform(post(OWNER + "/applications").header("Authorization", auth(owner)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.previousApplicationId").value(app.toString()));
        assertCounts(1);
    }
}
