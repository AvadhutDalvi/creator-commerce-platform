package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.repository.CampaignApplicationRepository;
import com.creatorcommerce.platform.campaign.repository.CampaignApplicationQueryRepository;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.mockito.Mockito.*;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignApplicationConcurrencyTest extends CampaignPostgresFixture {
    private static final String MINE = "/api/creator/applications";

    private JsonNode submit(UUID id, String token, int expected) throws Exception {
        return data(mvc.perform(post(DISCOVERY + "/" + id + "/applications").header("Authorization", token)
                .contentType("application/json").content("{\"message\":\"  plain\\r\\ntext  \"}")), expected);
    }

    private JsonNode history(String path, String token) throws Exception {
        return data(mvc.perform(get(path).header("Authorization", token))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0")), 200);
    }

    @MockitoSpyBean CampaignApplicationRepository writes;
    @MockitoSpyBean CampaignApplicationQueryRepository reads;
    @MockitoSpyBean CampaignPublicationTime clock;

    private int pid() {
        return db.queryForObject("select pg_backend_pid()", Integer.class);
    }

    private void blocked(int waiter, int blocker) {
        assertNotEquals(blocker, waiter);
        long deadline = System.nanoTime() + SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (db.queryForObject("select ? = any(pg_blocking_pids(?))", Boolean.class, blocker, waiter)) return;
        }
        fail("No observed PostgreSQL wait");
    }

    private void isolation(String level, String readOnly) {
        assertEquals(level, db.queryForObject("show transaction_isolation", String.class));
        assertEquals(readOnly, db.queryForObject("show transaction_read_only", String.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "rollback", "different"})
    void competingSubmissions(String mode) throws Exception {
        historical("APPROVED");
        UUID campaign = publishedDraft();
        prepareCreator();
        String first = creatorBearer;
        boolean different = mode.equals("different");
        boolean rollback = mode.equals("rollback");
        if (different) prepareCreator();
        var inserted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var contender = new CompletableFuture<Integer>();
        var original = new AtomicInteger();
        doAnswer(call -> {
            isolation("read committed", "off");
            if (!original.compareAndSet(0, pid())) contender.complete(pid());
            return call.callRealMethod();
        }).when(writes).lockParticipants(eq(campaign), any());
        doAnswer(call -> {
            var result = call.callRealMethod();
            if (pid() == original.get()) {
                inserted.countDown();
                assertTrue(release.await(25, SECONDS));
                if (rollback) throw new IllegalStateException("forced rollback");
            }
            return result;
        }).when(writes).insert(eq(campaign), any(), any(), any());
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> submit(campaign, first, rollback ? 500 : 201));
            Future<JsonNode> b;
            try {
                assertTrue(inserted.await(10, SECONDS));
                b = workers.submit(() -> submit(campaign, creatorBearer, different || rollback ? 201 : 409));
                int second = contender.get(10, SECONDS);
                assertNotEquals(original.get(), second);
                if (different) b.get(10, SECONDS);
                else blocked(second, original.get());
            } finally {
                release.countDown();
            }
            a.get(10, SECONDS);
            b.get(10, SECONDS);
        }
        assertEquals(different ? 2 : 1, db.queryForObject("select count(*) from applications where campaign_id=?",
                Integer.class, campaign));
        assertEquals(different ? 2 : 1, db.queryForObject("""
                select count(*) from audit_events where action='CAMPAIGN_APPLICATION_SUBMITTED'
                and metadata->>'campaignId'=?
                """, Integer.class, campaign.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"creatorDisabled", "creatorRole", "ownerDisabled", "ownerRole", "closed",
            "approval", "category", "midnight"})
    void waitsBeforeDeciding(String mode) throws Exception {
        prepareCreator();
        if (!mode.equals("approval")) historical("APPROVED");
        UUID id = historicalCampaign(LocalDate.of(2035, 1, 1));
        var now = new AtomicReference<>(Instant.parse("2035-01-01T18:29:59.999999999Z"));
        var ticks = new AtomicInteger();
        doAnswer(call -> {
            ticks.incrementAndGet();
            return new CampaignPublicationTime(Clock.fixed(now.get(), ZoneOffset.UTC)).submissionTime();
        }).when(clock).submissionTime();
        var reader = new CompletableFuture<Integer>();
        doAnswer(call -> {
            reader.complete(pid());
            return call.callRealMethod();
        }).when(writes).lockParticipants(eq(id), any());
        int expected = mode.startsWith("creator") ? 403 : Set.of("approval", "category").contains(mode) ? 201 : 404;
        try (var workers = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(status -> {
                int writer = pid();
                switch (mode) {
                    case "creatorDisabled" -> db.update("update users set is_active=false where id=?", creator.getId());
                    case "creatorRole" -> db.update("update users set role='ADMIN' where id=?", creator.getId());
                    case "ownerDisabled" -> db.update("update users set is_active=false where id=?", owner.getId());
                    case "ownerRole" -> db.update("update users set role='CREATOR' where id=?", owner.getId());
                    case "closed" -> db.update("update campaigns set status='CLOSED' where id=?", id);
                    default -> db.queryForObject("select id from campaigns where id=? for update", UUID.class, id);
                }
                var pending = workers.submit(() -> submit(id, creatorBearer, expected));
                blocked(reader.orTimeout(10, SECONDS).join(), writer);
                assertEquals(0, ticks.get());
                switch (mode) {
                    case "approval" -> historical("APPROVED");
                    case "category" -> db.update("update categories set is_active=false where id=?", category);
                    case "midnight" -> now.set(Instant.parse("2035-01-01T18:30:00Z"));
                }
                return pending;
            });
            var response = result.get(10, SECONDS);
            if (expected == 201) assertEquals("2035-01-01T18:29:59.999999Z", response.get("appliedAt").stringValue());
            if (mode.equals("midnight") || expected == 201) assertEquals(1, ticks.get());
            assertEquals(expected == 201 ? 1 : 0, db.queryForObject("select count(*) from applications where campaign_id=?",
                    Integer.class, id));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void historySnapshot(boolean business) throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        String original = submit(campaign, creatorBearer, 201).get("id").stringValue();
        String token = business ? bearer : creatorBearer;
        String path = business ? ROOT + "/" + campaign + "/applications" : MINE;
        var oldCreator = creator.getId();
        var reader = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        org.mockito.stubbing.Answer<Object> pause = call -> {
            var rows = call.callRealMethod();
            isolation("repeatable read", "on");
            reader.complete(pid());
            assertTrue(release.await(20, SECONDS));
            return rows;
        };
        if (business) doAnswer(pause).when(reads).applicants(any(), any(), any());
        else doAnswer(pause).when(reads).applications(any(), any());
        try (var workers = Executors.newSingleThreadExecutor()) {
            var pending = workers.submit(() -> history(path, token));
            try {
                int backend = reader.get(10, SECONDS);
                tx.executeWithoutResult(status -> {
                    assertNotEquals(backend, pid());
                    if (business) db.update("update creator_profiles set username='renamed' where user_id=?", oldCreator);
                    else db.update("update business_profiles set business_name='renamed' where id=?", profile);
                });
                if (business) prepareCreator();
                submit(business ? campaign : publishedDraft(), creatorBearer, 201);
            } finally {
                release.countDown();
            }
            var page = pending.get(10, SECONDS);
            assertEquals(1, page.get("totalElements").intValue());
            assertEquals(1, page.get("items").size());
            assertFalse(page.toString().contains("renamed"));
            assertEquals(original, page.get("items").get(0).get("id").stringValue());
            var fresh = history(path, token);
            assertEquals(2, fresh.get("totalElements").intValue());
            assertTrue(fresh.toString().contains("renamed"));
        }
    }
}
