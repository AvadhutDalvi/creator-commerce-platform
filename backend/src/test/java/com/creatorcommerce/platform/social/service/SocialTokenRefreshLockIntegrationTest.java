
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/**
 * Verifies PostgreSQL row locking serializes refreshes across separate transactions.
 */
@SpringBootTest
class SocialTokenRefreshLockIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SocialTokenRefreshService refreshService;

    @Autowired
    private TokenEncryptionService encryption;

    @MockitoBean
    private SocialOAuthTokenExchangeClient tokenClient;

    private UUID userId;
    private UUID creatorId;
    private UUID profileId;

    @AfterEach
    void cleanup() {
        if (profileId != null) {
            jdbc.update(
                    "delete from creator_platform_profiles where id = ?",
                    profileId
            );
        }

        if (creatorId != null) {
            jdbc.update(
                    "delete from creator_profiles where id = ?",
                    creatorId
            );
        }

        if (userId != null) {
            jdbc.update(
                    "delete from users where id = ?",
                    userId
            );
        }
    }

    @Test
    void concurrentYouTubeRefreshesAreSerializedByDatabaseRowLock() throws Exception {
        createYouTubeCredential();

        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        CountDownLatch finishProvider = new CountDownLatch(1);

        AtomicInteger providerCalls = new AtomicInteger();

        doAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerEntered.countDown();

            assertTrue(
                    finishProvider.await(10, TimeUnit.SECONDS),
                    "Provider should be released while the first transaction holds the row lock"
            );

            return new OAuthTokenResponse(
                    "fresh-access",
                    null,
                    3600L,
                    null,
                    "Bearer",
                    null
            );
        }).when(tokenClient).refreshYouTubeAccessToken(anyString());

        ExecutorService workers = Executors.newFixedThreadPool(2);

        try {
            Future<SocialTokenRefreshService.RefreshResult> first = workers.submit(
                    () -> refreshService.refreshCredential(profileId)
            );

            assertTrue(
                    providerEntered.await(10, TimeUnit.SECONDS),
                    "First refresh should reach the YouTube provider"
            );

            Future<SocialTokenRefreshService.RefreshResult> second = workers.submit(() -> {
                secondStarted.countDown();
                return refreshService.refreshCredential(profileId);
            });

            assertTrue(
                    secondStarted.await(5, TimeUnit.SECONDS),
                    "Second refresh worker should start"
            );

            // The first transaction is blocked inside the provider call
            // while holding the credential row lock.
            // Verify that PostgreSQL reports a lock wait before releasing it.
            assertTrue(
                    awaitDatabaseLockWait(),
                    "Second refresh should wait for the row lock held by the first transaction"
            );

            assertEquals(
                    1,
                    providerCalls.get(),
                    "Second refresh must not reach the provider while the first holds the lock"
            );

            finishProvider.countDown();

            assertEquals(
                    SocialTokenRefreshService.RefreshResult.REFRESHED,
                    first.get(15, TimeUnit.SECONDS)
            );

            assertEquals(
                    SocialTokenRefreshService.RefreshResult.REFRESHED,
                    second.get(15, TimeUnit.SECONDS)
            );

            assertEquals(
                    2,
                    providerCalls.get(),
                    "Both refreshes execute sequentially under the current YouTube policy"
            );

            assertTrue(jdbc.queryForObject(
                    "select last_refreshed_at > now() - interval '1 minute' "
                            + "from creator_platform_credentials "
                            + "where creator_platform_profile_id = ?",
                    Boolean.class,
                    profileId
            ));

        } finally {
            finishProvider.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    /**
     * Waits until PostgreSQL reports at least one active session waiting
     * on a database lock.
     *
     * In this controlled test, the expected lock waiter is the second
     * refresh transaction waiting for the credential row held by the first.
     */
    private boolean awaitDatabaseLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity "
                            + "where datname = current_database() "
                            + "and wait_event_type = 'Lock'",
                    Integer.class
            );

            if (waiting != null && waiting > 0) {
                return true;
            }

            Thread.sleep(25);
        }

        return false;
    }

    private void createYouTubeCredential() {
        userId = UUID.randomUUID();
        creatorId = UUID.randomUUID();
        profileId = UUID.randomUUID();

        UUID categoryId = jdbc.queryForObject(
                "select id from categories where slug = 'technology' limit 1",
                UUID.class
        );

        jdbc.update(
                "insert into users (id, full_name, email, password_hash, role) "
                        + "values (?, ?, ?, ?, 'CREATOR')",
                userId,
                "Refresh Lock Test",
                "refresh-lock-" + userId + "@example.test",
                "test-hash"
        );

        jdbc.update(
                "insert into creator_profiles (id, user_id, username, primary_category) "
                        + "values (?, ?, ?, 'technology')",
                creatorId,
                userId,
                "refreshlock" + userId.toString().replace("-", "")
        );

        jdbc.update(
                "insert into creator_platform_profiles "
                        + "(id, creator_profile_id, category_id, platform, platform_username, "
                        + "profile_url, provider_account_id, connection_status, ownership_verified_at) "
                        + "values (?, ?, ?, 'YOUTUBE', ?, ?, ?, 'CONNECTED', now())",
                profileId,
                creatorId,
                categoryId,
                "refreshlock_" + userId,
                "https://www.youtube.com/channel/" + profileId,
                "provider-" + profileId
        );

        jdbc.update(
                "insert into creator_platform_credentials "
                        + "(creator_platform_profile_id, access_token_ciphertext, "
                        + "refresh_token_ciphertext, token_expires_at, granted_scopes, "
                        + "credential_status, key_version, created_at) "
                        + "values (?, ?, ?, now() - interval '1 minute', "
                        + "ARRAY['https://www.googleapis.com/auth/youtube.readonly'], "
                        + "'ACTIVE', 1, now())",
                profileId,
                encryption.encrypt("old-access"),
                encryption.encrypt("old-refresh")
        );
    }
}
