package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.repository.CampaignDiscoveryRepository;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.zaxxer.hikari.HikariDataSource;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import javax.sql.DataSource;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Timeout(60)
class CampaignDiscoveryConcurrencyTest extends CampaignPostgresFixture {
    @MockitoSpyBean DataSource source;
    @MockitoSpyBean CampaignDiscoveryRepository repository;
    @MockitoSpyBean CampaignPublicationTime time;

    // The spy can initialize a pool distinct from the original bean's lazy pool.
    // Close the observed pool before Testcontainers stops this class's database.
    @AfterAll
    static void closeObservedPool(@Autowired DataSource source) throws SQLException {
        var pool = source.unwrap(HikariDataSource.class);
        pool.close();
        assertTrue(pool.isClosed());
    }

    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private volatile LocalDate date = today;
    private volatile Thread reader;
    private final List<String> queries = new ArrayList<>();
    private final CountDownLatch paused = new CountDownLatch(1);
    private final CountDownLatch resume = new CountDownLatch(1);
    private int pid;
    private String transaction;

    // Observe the physical connection used by each ORM and JDBC statement.
    // Diagnostic SQL goes directly to the delegate and is excluded from counts.
    private void record(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement();
             var rs = statement.executeQuery("""
                     select pg_backend_pid(), virtualtransaction, current_setting('transaction_isolation'),
                            current_setting('transaction_read_only')
                     from pg_locks where pid=pg_backend_pid() and locktype='virtualxid' and granted
                     """)) {
            assertTrue(rs.next());
            if (queries.isEmpty()) {
                pid = rs.getInt(1);
                transaction = rs.getString(2);
                assertNotNull(transaction);
            }
            assertEquals(pid, rs.getInt(1));
            assertEquals(transaction, rs.getString(2));
            assertEquals("repeatable read", rs.getString(3));
            assertEquals("on", rs.getString(4));
            assertFalse(connection.getAutoCommit());
        }
        queries.add(sql.toLowerCase(Locale.ROOT));
    }

    private Connection observe(Connection delegate) {
        var proxy = new ProxyFactory();
        proxy.setTarget(delegate);
        proxy.setInterfaces(Connection.class);
        proxy.addAdvice((MethodInterceptor) invocation -> {
            Object result = invocation.proceed();
            if (result instanceof PreparedStatement prepared) {
                String sql = (String) invocation.getArguments()[0];
                var wrapper = new ProxyFactory();
                wrapper.setTarget(prepared);
                wrapper.setInterfaces(PreparedStatement.class);
                wrapper.addAdvice((MethodInterceptor) execution -> {
                    if (execution.getMethod().getName().startsWith("execute")) {
                        record(delegate, sql);
                    }
                    return execution.proceed();
                });
                return wrapper.getProxy();
            }
            return result;
        });
        return (Connection) proxy.getProxy();
    }

    @BeforeEach
    void setupReader() throws Exception {
        prepareCreator();
        doAnswer(call -> {
            Connection actual = (Connection) call.callRealMethod();
            return reader == Thread.currentThread() ? observe(actual) : actual;
        }).when(source).getConnection();
        doAnswer(call -> date).when(time).businessDate();
    }

    @AfterEach
    void retireBusiness() {
        db.update("update users set is_active=false where id=?", owner.getId());
    }

    private JsonNode observed(String suffix) throws Exception {
        queries.clear();
        reader = Thread.currentThread();
        try {
            return discover(suffix);
        } finally {
            reader = null;
        }
    }

    private void plan(boolean detail) {
        assertEquals(detail ? 3 : 4, queries.size(), queries::toString);
        assertTrue(queries.get(0).contains("from users"));
        assertTrue(queries.get(1).contains("from creator_profiles"));
        assertTrue(queries.get(2).contains("from campaigns"));
        if (!detail) {
            assertTrue(queries.get(2).contains("order by"));
            assertTrue(queries.get(3).contains("select count(*) from campaigns"));
        }
    }

    @Test
    void boundedQueryCountAcrossPageSizesAndDetail() throws Exception {
        historical("APPROVED");
        UUID id = historicalCampaign(today);
        assertEquals(1, observed("").get("items").size());
        plan(false);
        for (int i = 1; i < 30; i++) historicalCampaign(today);
        assertEquals(30, observed("?size=50").get("items").size());
        plan(false);
        assertEquals(id.toString(), observed("/" + id).get("id").stringValue());
        plan(true);
    }

    enum Change { PUBLICATION, BUSINESS_DISABLED, OWNER_ROLE, CREATOR_DISABLED, CREATOR_ROLE,
        APPROVAL, CATEGORY, MIDNIGHT, DETAIL }

    private void pause() throws InterruptedException {
        paused.countDown();
        assertTrue(resume.await(20, TimeUnit.SECONDS));
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void committedChangeIsVisibleOnlyOnFreshRequest(Change change) throws Exception {
        if (change != Change.APPROVAL) historical("APPROVED");
        UUID id = historicalCampaign(today);
        UUID draftId = change == Change.PUBLICATION ? readyDraft() : null;
        boolean detail = change == Change.DETAIL;
        String suffix = detail ? "/" + id : "";
        boolean between = change == Change.PUBLICATION || change == Change.MIDNIGHT;
        if (between) {
            doAnswer(call -> {
                Object rows = call.callRealMethod();
                pause();
                return rows;
            }).when(repository).summaries(any(), any());
        } else {
            doAnswer(call -> {
                pause();
                return date;
            }).when(time).businessDate();
        }

        var executor = Executors.newSingleThreadExecutor();
        JsonNode original;
        try {
            var request = executor.submit(() -> observed(suffix));
            assertTrue(paused.await(15, TimeUnit.SECONDS));
            assertEquals(between ? 3 : 2, queries.size());
            if (change == Change.MIDNIGHT) {
                date = today.plusDays(1);
            } else {
                tx.executeWithoutResult(status -> {
                    assertNotEquals(pid, db.queryForObject("select pg_backend_pid()", Integer.class));
                    switch (change) {
                        case PUBLICATION -> {
                            try {
                                publish(draftId, 0).andExpect(status().isOk());
                            } catch (Exception ex) {
                                throw new AssertionError(ex);
                            }
                        }
                        case BUSINESS_DISABLED, DETAIL -> db.update("update users set is_active=false where id=?", owner.getId());
                        case OWNER_ROLE -> db.update("update users set role='CREATOR' where id=?", owner.getId());
                        case CREATOR_DISABLED -> db.update("update users set is_active=false where id=?", creator.getId());
                        case CREATOR_ROLE -> db.update("update users set role='BUSINESS_OWNER' where id=?", creator.getId());
                        case APPROVAL -> historical("APPROVED");
                        case CATEGORY -> db.update("update categories set name='Renamed', is_active=false where id=?", category);
                        default -> fail();
                    }
                });
            }
            assertFalse(request.isDone());
            resume.countDown();
            original = request.get(15, TimeUnit.SECONDS);
        } finally {
            resume.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
        plan(detail);
        if (detail) {
            assertEquals(id.toString(), original.get("id").stringValue());
            mvc.perform(get(DISCOVERY + suffix).header("Authorization", creatorBearer)).andExpect(status().isNotFound());
            return;
        }
        int before = change == Change.APPROVAL ? 0 : 1;
        assertEquals(before, original.get("items").size());
        assertEquals(before, original.get("totalElements").longValue());
        if (before == 1) assertEquals(id.toString(), original.at("/items/0/id").stringValue());
        if (change == Change.CREATOR_DISABLED || change == Change.CREATOR_ROLE) {
            mvc.perform(get(DISCOVERY).header("Authorization", creatorBearer)).andExpect(status().isForbidden());
            return;
        }
        var fresh = discover("");
        int after = switch (change) {
            case PUBLICATION -> 2;
            case APPROVAL, CATEGORY -> 1;
            default -> 0;
        };
        assertEquals(after, fresh.get("totalElements").longValue());
        assertEquals(after, fresh.get("items").size());
        if (change == Change.CATEGORY) {
            assertTrue(original.at("/items/0/category/active").booleanValue());
            assertNotEquals("Renamed", original.at("/items/0/category/name").stringValue());
            assertFalse(fresh.at("/items/0/category/active").booleanValue());
            assertEquals("Renamed", fresh.at("/items/0/category/name").stringValue());
        }
    }
}
