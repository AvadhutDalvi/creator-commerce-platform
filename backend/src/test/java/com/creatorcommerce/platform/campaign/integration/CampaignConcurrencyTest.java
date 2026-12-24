package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.business.repository.BusinessProfileRepository;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import org.aopalliance.intercept.MethodInterceptor;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.bean.override.convention.TestBean;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "spring.jpa.properties.hibernate.session_factory.statement_inspector="
        + "com.creatorcommerce.platform.campaign.integration.CampaignConcurrencyTest$SqlProbe")
@Timeout(40)
class CampaignConcurrencyTest extends CampaignPostgresFixture {
    @Autowired BusinessProfileRepository profiles;

    // Only the worker executing the observed MVC request sees the probe.
    public static class SqlProbe implements StatementInspector {
        private static final ThreadLocal<Consumer<String>> observer = new ThreadLocal<>();

        @Override
        public String inspect(String sql) {
            var callback = observer.get();
            if (callback != null) callback.accept(sql);
            return sql;
        }

        static <T> T during(Consumer<String> observer, Callable<T> action) throws Exception {
            SqlProbe.observer.set(observer);
            try {
                return action.call();
            } finally {
                SqlProbe.observer.remove();
            }
        }
    }

    private int pid() {
        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        return db.queryForObject("select pg_backend_pid()", Integer.class);
    }

    private static <T> T await(CompletableFuture<T> signal) {
        return signal.orTimeout(10, SECONDS).join();
    }

    @ParameterizedTest
    @ValueSource(strings = {"is_active=false", "role='CREATOR'"})
    void detailSnapshotSurvivesRevocation(String change) throws Exception {
        UUID id = draft();
        var before = read("/" + id);
        var paused = new CompletableFuture<Integer>();
        var committed = new CompletableFuture<Void>();
        var isolation = new CompletableFuture<String>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var response = pool.submit(() -> SqlProbe.during(sql -> {
                // The owner-scoped campaign SELECT follows complete actor resolution.
                if (sql.contains(" from campaigns ")) {
                    isolation.complete(db.queryForObject("show transaction_isolation", String.class));
                    paused.complete(pid());
                    await(committed);
                }
            }, () -> read("/" + id)));
            try {
                int reader = await(paused);
                tx.executeWithoutResult(s -> {
                    assertNotEquals(reader, pid());
                    assertEquals(1, db.update("update users set " + change + " where id=?", owner.getId()));
                });
                tx.executeWithoutResult(s -> {
                    assertNotEquals(reader, pid());
                    assertEquals(1, db.update("update campaigns set title='Later',version=version+1 where id=?", id));
                });
                assertTrue(db.queryForObject("select " + change + " from users where id=?", Boolean.class, owner.getId()));
                assertEquals("Later", db.queryForObject("select title from campaigns where id=?", String.class, id));
            } finally {
                committed.complete(null);
            }
            var actual = response.get(10, SECONDS);
            mvc.perform(get(ROOT + "/" + id).header("Authorization", bearer)).andExpect(status().isForbidden());
            assertAll(() -> assertEquals("repeatable read", await(isolation)),
                    () -> assertEquals("Launch", actual.get("title").stringValue()),
                    () -> assertEquals(before, actual));
        }
    }

    private int putStatus(UUID id, String title) throws Exception {
        return update(id, edit(title, 0)).andReturn().getResponse().getStatus();
    }

    private boolean blockedBy(int waiter, int holder) {
        return db.queryForObject("select ? = any(pg_blocking_pids(?))", Boolean.class, holder, waiter);
    }

    private void awaitBlockedWriter(int waiter, int holder) {
        assertNotEquals(holder, waiter);
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        do {
            if (blockedBy(waiter, holder)) return;
        } while (System.nanoTime() < deadline);
        fail("No PostgreSQL waiter observed on the holding transaction");
    }

    // The first transaction holds its change until PostgreSQL confirms the competing write is waiting.
    private int compete(Runnable change, Callable<Integer> waiting) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(transaction -> {
                int holder = pid();
                change.run();
                var waiter = new CompletableFuture<Integer>();
                var future = pool.submit(() -> SqlProbe.during(sql -> {
                    if (!waiter.isDone()) waiter.complete(pid());
                }, waiting));
                awaitBlockedWriter(await(waiter), holder);
                return future;
            });
            return result.get(10, SECONDS);
        }
    }

    @Test
    void unrelatedWaiterCannotSatisfyExpectedPair() throws Exception {
        UUID id = draft();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var release = new CompletableFuture<Void>();
            var intended = new CompletableFuture<Integer>();
            var unrelated = new CompletableFuture<Integer>();
            var idle = pool.submit(() -> tx.executeWithoutResult(s -> {
                intended.complete(pid());
                await(release);
            }));
            try {
                var worker = tx.execute(s -> {
                    int holder = pid();
                    db.update("update campaigns set title='Holding' where id=?", id);
                    var waiting = pool.submit(() -> tx.executeWithoutResult(other -> {
                        unrelated.complete(pid());
                        db.update("update campaigns set title='Released' where id=?", id);
                    }));
                    awaitBlockedWriter(await(unrelated), holder);
                    assertFalse(blockedBy(await(intended), holder));
                    return waiting;
                });
                worker.get(10, SECONDS);
            } finally {
                release.complete(null);
            }
            idle.get(10, SECONDS);
        }
    }

    @Test
    void competingPutsWithSameVersion() throws Exception {
        UUID id = draft();
        int code = compete(() -> {
            try {
                assertEquals(200, putStatus(id, "First"));
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        }, () -> putStatus(id, "Second"));
        assertEquals(409, code);
        var row = read("/" + id);
        assertEquals("First", row.get("title").stringValue());
        assertEquals(1, row.get("version").intValue());
    }

    @Test
    void waitingPutSeesCommittedStatus() throws Exception {
        UUID id = draft();
        assertEquals(409, compete(() -> db.update("update campaigns set status='CLOSED' where id=?", id),
                () -> putStatus(id, "Invalid")));
        assertEquals("CLOSED", read("/" + id).get("status").stringValue());
        assertUnchanged(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"is_active=false", "role='CREATOR'"})
    void waitingPutRefreshesAccount(String change) throws Exception {
        UUID id = draft();
        assertEquals(403, compete(() -> db.update("update users set " + change + " where id=?", owner.getId()),
                () -> putStatus(id, "Invalid")));
        assertUnchanged(id);
    }

    @Test
    void waitingCreateRefreshesAccount() throws Exception {
        assertEquals(403, compete(() -> db.update("update users set is_active=false where id=?", owner.getId()),
                () -> create(form()).andReturn().getResponse().getStatus()));
        assertEquals(0, db.queryForObject("select count(*) from campaigns where business_profile_id=?", Integer.class, profile));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void categoryDeactivationWinsWhileWriterWaits(boolean creating) throws Exception {
        UUID id = draft();
        assertEquals(400, compete(() -> db.update("update categories set is_active=false where id=?", category),
                () -> creating ? create(form()).andReturn().getResponse().getStatus() : putStatus(id, "Invalid")));
        assertUnchanged(id);
        assertEquals(1, read("").get("totalElements").intValue());
    }

    private static final Instant MIDNIGHT = Instant.parse("2030-02-02T18:30:00Z");
    private static final AtomicReference<Instant> now = new AtomicReference<>();
    @TestBean CampaignPublicationTime publicationTime;

    static CampaignPublicationTime publicationTime() {
        Clock clock = org.mockito.Mockito.mock(Clock.class);
        org.mockito.Mockito.when(clock.instant()).thenAnswer(call -> now.get());
        return new CampaignPublicationTime(clock);
    }

    @BeforeEach
    void beforeMidnight() {
        now.set(MIDNIGHT.minusSeconds(1));
    }

    @Override
    protected String publicationForm() {
        return form().replace("2001-01-01", "2030-02-02");
    }

    private int publication(UUID id) throws Exception {
        return publish(id, 0).andReturn().getResponse().getStatus();
    }

    private void succeeds(Callable<Integer> request) {
        try {
            assertEquals(200, request.call());
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private void publishedOnce(UUID id) throws Exception {
        var detail = read("/" + id);
        assertEquals("PUBLISHED", detail.get("status").stringValue());
        assertEquals(1, detail.get("version").longValue());
        assertEquals(1, events(id));
        assertTrue(db.queryForObject("""
                select published_at=created_at_expected and published_at=? from campaigns
                join (select entity_id,created_at as created_at_expected from audit_events
                      where action='CAMPAIGN_PUBLISHED') a on a.entity_id=campaigns.id where campaigns.id=?
                """, Boolean.class, MIDNIGHT.minusSeconds(1).atOffset(java.time.ZoneOffset.UTC), id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"publish", "edit", "unchanged", "publishThenEdit"})
    void competingCampaignWriters(String first) throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        boolean editFirst = first.equals("edit") || first.equals("unchanged");
        int result = compete(() -> succeeds(() -> editFirst
                        ? update(id, edit(first.equals("edit") ? "Edited" : "Launch", 0)
                                .replace("2001-01-01", "2030-02-02")).andReturn().getResponse().getStatus()
                        : publication(id)),
                () -> first.equals("publishThenEdit") ? putStatus(id, "Too late") : publication(id));
        assertEquals(first.equals("unchanged") ? 200 : 409, result);
        if (first.equals("edit")) {
            var row = read("/" + id);
            assertEquals("Edited", row.get("title").stringValue());
            assertEquals("DRAFT", row.get("status").stringValue());
            assertEquals(1, row.get("version").intValue());
            assertEquals(0, events(id));
        } else {
            publishedOnce(id);
        }
    }

    private int invalidate(String change) {
        return change.equals("category")
                ? db.update("update categories set is_active=false where id=?", category)
                : db.update("update users set " + change + " where id=?", owner.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"category", "role='CREATOR'", "is_active=false"})
    void invalidationBeforePublication(String change) throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        assertEquals(change.equals("category") ? 400 : 403,
                compete(() -> assertEquals(1, invalidate(change)), () -> publication(id)));
        assertUnchanged(id);
        assertEquals(0, events(id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"category", "role='CREATOR'", "is_active=false"})
    void invalidationWaitsForPublication(String change) throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        var waiter = new CompletableFuture<Integer>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(transaction -> {
                succeeds(() -> publication(id));
                int holder = pid();
                var writer = pool.submit(() -> tx.execute(other -> {
                    waiter.complete(pid());
                    return invalidate(change);
                }));
                awaitBlockedWriter(await(waiter), holder);
                return writer;
            });
            assertEquals(1, result.get(10, SECONDS));
        }
        assertEquals(1, events(id));
        assertTrue(db.queryForObject("select version=1 and status='PUBLISHED' from campaigns where id=?",
                Boolean.class, id));
    }

    @Test
    void independentPublicationsDoNotSerialize() throws Exception {
        historical("APPROVED");
        UUID first = readyDraft();
        UUID second = readyDraft();
        try (var pool = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(transaction -> {
                succeeds(() -> publication(first));
                succeeds(() -> pool.submit(() -> publication(second)).get(10, SECONDS));
                assertEquals(1, events(second));
            });
        }
        publishedOnce(first);
        publishedOnce(second);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void midnightWhileWaitingForLock(boolean campaignLock) throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        var waiter = new CompletableFuture<Integer>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(transaction -> {
                int holder = pid();
                db.queryForObject(campaignLock ? "select id from campaigns where id=? for update"
                        : "select id from categories where id=? for update", UUID.class, campaignLock ? id : category);
                var writer = pool.submit(() -> SqlProbe.during(sql -> {
                    if (!waiter.isDone()) waiter.complete(pid());
                }, () -> publication(id)));
                awaitBlockedWriter(await(waiter), holder);
                now.set(MIDNIGHT);
                return writer;
            });
            assertEquals(400, result.get(10, SECONDS));
        }
        assertUnchanged(id);
        assertEquals(0, events(id));
    }

    @Test
    void managedApprovalCommitsBeforeEligibilityStatement() throws Exception {
        UUID id = readyDraft();
        String path = pendingDecisionPath();
        String admin = auth(user(UserRole.ADMIN));
        var checking = new CompletableFuture<Integer>();
        var committed = new CompletableFuture<Void>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = pool.submit(() -> SqlProbe.during(sql -> {
                if (sql.contains(" from verification_applications ")) {
                    assertEquals("read committed", db.queryForObject("show transaction_isolation", String.class));
                    checking.complete(pid());
                    await(committed);
                }
            }, () -> publication(id)));
            try {
                int reader = await(checking);
                tx.executeWithoutResult(transaction -> {
                    assertNotEquals(reader, pid());
                    try {
                        approve(path, admin);
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                });
            } finally {
                committed.complete(null);
            }
            assertEquals(200, result.get(10, SECONDS));
        }
        publishedOnce(id);
    }

    @Test
    void uncommittedManagedApprovalIsInvisibleUntilRetry() throws Exception {
        UUID id = readyDraft();
        String path = pendingDecisionPath();
        String admin = auth(user(UserRole.ADMIN));
        try (var pool = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(transaction -> {
                try {
                    approve(path, admin);
                    int reviewer = pid();
                    assertEquals(403, pool.submit(() -> SqlProbe.during(sql -> {
                        if (sql.contains(" from verification_applications ")) assertNotEquals(reviewer, pid());
                    }, () -> publication(id))).get(10, SECONDS));
                    assertEquals(0, events(id));
                    assertUnchanged(id);
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            });
        }
        assertEquals(200, publication(id));
        publishedOnce(id);
    }

    private void assertUnchanged(UUID id) {
        assertTrue(db.queryForObject("select title='Launch' and version=0 from campaigns where id=?", Boolean.class, id));
    }

    @Test
    void rollbackAfterFlush() throws Exception {
        UUID id = draft();
        var before = read("/" + id);
        tx.executeWithoutResult(transaction -> {
            try {
                assertEquals(1, data(update(id, edit("Rolled back", 0)), 200).get("version").intValue());
                transaction.setRollbackOnly();
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        assertEquals(before, read("/" + id));
    }

    @Test
    void independentDraftCanCommitWhileFirstEditStillHoldsLocks() throws Exception {
        UUID first = draft();
        UUID second = draft();
        try (var pool = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(transaction -> {
                try {
                    assertEquals(200, putStatus(first, "First"));
                    assertEquals(200, pool.submit(() -> putStatus(second, "Second")).get(10, SECONDS));
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            });
        }
        for (var id : new UUID[]{first, second}) assertEquals(1, read("/" + id).get("version").intValue());
    }

    @Test
    void creationBetweenContentAndCount() throws Exception {
        draft();
        draft();
        var original = read("?size=1");
        assertEquals(2, original.get("totalElements").intValue());
        var reader = new CompletableFuture<Integer>();
        var beforeCount = new CompletableFuture<Void>();
        var inserted = new CompletableFuture<Void>();
        var afterCount = new CompletableFuture<Void>();
        var observed = new CompletableFuture<Void>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var listing = pool.submit(() -> SqlProbe.during(sql -> {
                if (!sql.contains(" from campaigns ")) return;
                if (sql.contains("count(")) {
                    beforeCount.complete(null);
                    await(inserted);
                } else {
                    reader.complete(pid());
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void beforeCommit(boolean readOnly) {
                            afterCount.complete(null);
                            await(observed);
                        }
                    });
                }
            }, () -> read("?size=1")));
            try {
                await(beforeCount);
                // Verify completed SQL from another session, independently of Hibernate's preparation callbacks.
                String content = lastStatement(await(reader));
                assertTrue(content.contains(" from campaigns ") && content.contains(" order by "));
                draft();
                inserted.complete(null);
                await(afterCount);
                String count = lastStatement(await(reader));
                assertTrue(count.contains("count(") && count.contains(" from campaigns "));
            } finally {
                inserted.complete(null);
                observed.complete(null);
            }
            assertEquals(original, listing.get(10, SECONDS));
            assertEquals(3, read("?size=1").get("totalElements").intValue());
        }
    }

    private String lastStatement(int reader) {
        return db.queryForObject("""
                select query from pg_stat_activity where pid=? and pid<>pg_backend_pid()
                and state='idle in transaction'
                """, String.class, reader);
    }

    @Test
    void creationAfterSnapshotCannotChangePageOrCount() throws Exception {
        UUID original = draft();
        var snapshot = new CountDownLatch(1);
        var committed = new CountDownLatch(1);
        Advised proxy = (Advised) profiles;
        MethodInterceptor pause = invocation -> {
            Object result = invocation.proceed();
            if (invocation.getMethod().getName().equals("findByUserId") && Thread.currentThread().getName().equals("c1-list")) {
                assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
                assertEquals(Connection.TRANSACTION_REPEATABLE_READ,
                        TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
                snapshot.countDown();
                assertTrue(committed.await(10, SECONDS));
            }
            return result;
        };
        proxy.addAdvice(0, pause);
        try (var pool = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("c1-list").factory())) {
            var listing = pool.submit(() -> read("?size=1"));
            try {
                assertTrue(snapshot.await(10, SECONDS));
                draft();
            } finally {
                committed.countDown();
            }
            var page = listing.get(10, SECONDS);
            assertEquals(original.toString(), page.get("items").get(0).get("id").stringValue());
            assertEquals(1, page.get("totalElements").intValue());
            assertEquals(2, read("?size=1").get("totalElements").intValue());
        } finally {
            proxy.removeAdvice(pause);
        }
    }
}
