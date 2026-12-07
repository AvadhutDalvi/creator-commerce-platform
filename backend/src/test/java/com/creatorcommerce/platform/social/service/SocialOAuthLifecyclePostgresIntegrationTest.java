package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.social.dto.OAuthStartResponse;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.entity.SocialOAuthTransaction;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * PostgreSQL 17 concurrency and lifecycle coverage. The class always overrides the
 * application datasource with a disposable Testcontainer; it never uses application.properties' datasource.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class SocialOAuthLifecyclePostgresIntegrationTest {

    private static final String TEST_DATABASE_NAME = "social_lifecycle_it";
    private static final String TEST_DATABASE_USERNAME = "social_it_"
            + UUID.randomUUID().toString().replace("-", "");
    private static final String TEST_DATABASE_PASSWORD = UUID.randomUUID()
            + UUID.randomUUID().toString() + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(TEST_DATABASE_NAME)
            .withUsername(TEST_DATABASE_USERNAME)
            .withPassword(TEST_DATABASE_PASSWORD);

    private static final String TEST_JWT_KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final String TEST_ENCRYPTION_KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> TEST_JWT_KEY);
        properties.add("social.token-encryption-key", () -> TEST_ENCRYPTION_KEY);
    }

    @Autowired private UserRepository userRepository;
    @Autowired private CreatorProfileRepository creatorProfileRepository;
    @Autowired private CreatorProfileCategoryRepository creatorCategoryRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CreatorPlatformProfileRepository profileRepository;
    @Autowired private CreatorPlatformCredentialRepository credentialRepository;
    @Autowired private SocialOAuthTransactionRepository transactionRepository;
    @Autowired private SocialAccountDisconnectService disconnectService;
    @Autowired private SocialOAuthService oauthService;
    @Autowired private SocialOAuthCallbackPersistenceService callbackPersistence;
    @Autowired private SocialOAuthCallbackService callbackService;
    @Autowired private SocialTokenRefreshService refreshService;
    @Autowired private SocialCredentialService credentialService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoBean private SocialOAuthAuthorizationUrlBuilder urlBuilder;
    @MockitoBean private SocialOAuthTokenExchangeClient tokenClient;
    @MockitoBean private SocialProviderIdentityClient identityClient;
    @MockitoBean private TokenEncryptionService encryptionService;

    private User user;
    private CreatorProfile creator;
    private Category category;
    private CreatorPlatformProfile profile;

    @BeforeEach
    void createCreatorFixture() throws SQLException {
        assertDisposablePostgresDatasource();
        when(encryptionService.encrypt(anyString())).thenReturn("test-ciphertext");
        when(encryptionService.decrypt(anyString())).thenReturn("test-refresh-token");
        when(urlBuilder.buildAuthorizationUrl(any(), anyString(), anyString(), anyString(), anyBoolean()))
                .thenReturn("https://accounts.google.com/test");
        category = categoryRepository.findAllByActiveTrueOrderByNameAsc().stream()
                .filter(candidate -> "technology".equals(candidate.getSlug()))
                .findFirst().orElseThrow();
        user = userRepository.save(new User("Integration Creator",
                "social-it-" + UUID.randomUUID() + "@example.test", "test-hash", UserRole.CREATOR));
        creator = creatorProfileRepository.save(new CreatorProfile(user,
                "creator" + UUID.randomUUID().toString().replace("-", ""),
                null, null, null, "technology"));
        creatorCategoryRepository.save(new CreatorProfileCategory(creator, category));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void callbackAndDisconnectSerializeWithoutRestoringConnectedState() throws Exception {
        profile = createYouTubeProfile("callback-race-channel");
        credentialService.saveTokens(profile, "old-access", "old-refresh",
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        String stateHash = createProcessingTransaction();
        CountDownLatch callbackAtEncryption = new CountDownLatch(1);
        CountDownLatch releaseCallback = new CountDownLatch(1);
        when(encryptionService.encrypt("callback-access")).thenAnswer(invocation -> {
            callbackAtEncryption.countDown();
            assertTrue(releaseCallback.await(10, TimeUnit.SECONDS));
            return "callback-access-cipher";
        });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> callback = workers.submit(() -> callbackPersistence.persistConnection(
                    callbackContext(stateHash), identity("callback-race-channel"),
                    youtubeToken("callback-access", "callback-refresh")));
            assertTrue(callbackAtEncryption.await(10, TimeUnit.SECONDS));
            Future<?> disconnect = workers.submit(() -> runAsCreator(() -> disconnectService.disconnect(profile.getId())));
            assertTrue(awaitDatabaseLockWait());
            releaseCallback.countDown();
            callback.get(15, TimeUnit.SECONDS);
            disconnect.get(15, TimeUnit.SECONDS);

            assertEquals(SocialConnectionStatus.DISCONNECTED,
                    profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());
            assertTrue(credentialRepository.findById(profile.getId()).isEmpty());
            assertEquals(OAuthTransactionStatus.SUCCEEDED,
                    transactionRepository.findById(stateHash).orElseThrow().getStatus());
        } finally {
            releaseCallback.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void disconnectWinningBeforeCallbackPersistenceLeavesCancelledTransactionDisconnected()
            throws Exception {
        profile = createYouTubeProfile("disconnect-wins-channel");
        credentialService.saveTokens(profile, "old-access", "old-refresh",
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        String state = createPendingOAuthState();
        when(tokenClient.exchangeAuthorizationCode(eq(SocialPlatform.YOUTUBE),
                eq("disconnect-wins-code"), anyString())).thenReturn(
                youtubeToken("callback-access", "callback-refresh"));
        CountDownLatch callbackWaitingForIdentity = new CountDownLatch(1);
        CountDownLatch releaseCallback = new CountDownLatch(1);
        when(identityClient.fetchIdentity(eq(SocialPlatform.YOUTUBE), anyString())).thenAnswer(invocation -> {
            callbackWaitingForIdentity.countDown();
            assertTrue(releaseCallback.await(10, TimeUnit.SECONDS));
            return identity("disconnect-wins-channel");
        });

        ExecutorService workers = Executors.newSingleThreadExecutor();
        try {
            Future<?> callback = workers.submit(() -> callbackService.handleCallback(
                    SocialPlatform.YOUTUBE, "disconnect-wins-code", state, null));
            assertTrue(callbackWaitingForIdentity.await(10, TimeUnit.SECONDS));

            runAsCreator(() -> disconnectService.disconnect(profile.getId()));
            assertEquals(OAuthTransactionStatus.CANCELLED,
                    transactionRepository.findById(hashState(state)).orElseThrow().getStatus());
            releaseCallback.countDown();
            java.util.concurrent.ExecutionException callbackFailure = assertThrows(
                    java.util.concurrent.ExecutionException.class,
                    () -> callback.get(15, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, callbackFailure.getCause());

            assertEquals(SocialConnectionStatus.DISCONNECTED,
                    profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());
            assertTrue(credentialRepository.findById(profile.getId()).isEmpty());
            assertEquals(OAuthTransactionStatus.CANCELLED,
                    transactionRepository.findById(hashState(state)).orElseThrow().getStatus());
        } finally {
            releaseCallback.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void refreshAndDisconnectSerializeAndDisconnectRemovesRefreshedCredential() throws Exception {
        profile = createYouTubeProfile("refresh-race-channel");
        credentialService.saveTokens(profile, "old-access", "old-refresh",
                OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(tokenClient.refreshYouTubeAccessToken(anyString())).thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerEntered.countDown();
            assertTrue(releaseProvider.await(10, TimeUnit.SECONDS));
            return youtubeToken("new-access", null);
        });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<SocialTokenRefreshService.RefreshResult> refresh = workers.submit(
                    () -> refreshService.refreshCredential(profile.getId()));
            assertTrue(providerEntered.await(10, TimeUnit.SECONDS));
            Future<?> disconnect = workers.submit(() -> runAsCreator(() -> disconnectService.disconnect(profile.getId())));
            assertTrue(awaitDatabaseLockWait());
            releaseProvider.countDown();
            assertEquals(SocialTokenRefreshService.RefreshResult.REFRESHED,
                    refresh.get(15, TimeUnit.SECONDS));
            disconnect.get(15, TimeUnit.SECONDS);
            assertEquals(1, providerCalls.get());
            assertEquals(SocialConnectionStatus.DISCONNECTED,
                    profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());
            assertTrue(credentialRepository.findById(profile.getId()).isEmpty());
        } finally {
            releaseProvider.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void oauthInitiationRacingDisconnectIsCancelledAndFreshInitiationRemainsPossible() throws Exception {
        profile = createYouTubeProfile("start-race-channel");
        credentialService.saveTokens(profile, "access", "refresh",
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        CountDownLatch urlBuildEntered = new CountDownLatch(1);
        CountDownLatch releaseUrlBuild = new CountDownLatch(1);
        when(urlBuilder.buildAuthorizationUrl(any(), anyString(), anyString(), anyString(), anyBoolean()))
                .thenAnswer(invocation -> {
                    urlBuildEntered.countDown();
                    assertTrue(releaseUrlBuild.await(10, TimeUnit.SECONDS));
                    return "https://accounts.google.com/test";
                });

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<OAuthStartResponse> start = workers.submit(() -> runAsCreatorResult(
                    () -> oauthService.createAuthorizationRequest(SocialPlatform.YOUTUBE, category.getId())));
            assertTrue(urlBuildEntered.await(10, TimeUnit.SECONDS));
            Future<?> disconnect = workers.submit(() -> runAsCreator(() -> disconnectService.disconnect(profile.getId())));
            assertTrue(awaitDatabaseLockWait());
            releaseUrlBuild.countDown();
            OAuthStartResponse started = start.get(15, TimeUnit.SECONDS);
            disconnect.get(15, TimeUnit.SECONDS);
            String startedHash = hashState(started.state());
            assertEquals(OAuthTransactionStatus.CANCELLED,
                    transactionRepository.findById(startedHash).orElseThrow().getStatus());

            OAuthStartResponse fresh = runAsCreatorResult(() ->
                    oauthService.createAuthorizationRequest(SocialPlatform.YOUTUBE, category.getId()));
            assertEquals(OAuthTransactionStatus.PENDING,
                    transactionRepository.findById(hashState(fresh.state())).orElseThrow().getStatus());
        } finally {
            releaseUrlBuild.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void reconnectReusesDisconnectedProfileAndMissingRefreshTokenDoesNotReconnect() {
        profile = createYouTubeProfile("reconnect-channel");
        String cancelledCallbackState = createProcessingTransaction();
        runAsCreator(() -> disconnectService.disconnect(profile.getId()));
        assertThrows(IllegalStateException.class, () -> callbackPersistence.persistConnection(
                callbackContext(cancelledCallbackState), identity("reconnect-channel"),
                youtubeToken("stale-access", "stale-refresh")));
        assertEquals(OAuthTransactionStatus.CANCELLED,
                transactionRepository.findById(cancelledCallbackState).orElseThrow().getStatus());
        assertEquals(SocialConnectionStatus.DISCONNECTED,
                profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());

        when(tokenClient.exchangeAuthorizationCode(eq(SocialPlatform.YOUTUBE),
                eq("missing-refresh-code"), anyString())).thenReturn(youtubeToken("new-access", null));
        when(identityClient.fetchIdentity(eq(SocialPlatform.YOUTUBE), anyString()))
                .thenReturn(identity("reconnect-channel"));
        OAuthStartResponse missingRefreshStart = startYouTubeOAuth();
        assertThrows(SocialOAuthActionRequiredException.class, () -> callbackService.handleCallback(
                SocialPlatform.YOUTUBE, "missing-refresh-code", missingRefreshStart.state(), null));
        assertEquals(SocialConnectionStatus.DISCONNECTED,
                profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());
        assertTrue(credentialRepository.findById(profile.getId()).isEmpty());
        assertEquals(OAuthTransactionStatus.FAILED,
                transactionRepository.findById(hashState(missingRefreshStart.state())).orElseThrow().getStatus());

        when(tokenClient.exchangeAuthorizationCode(eq(SocialPlatform.YOUTUBE),
                eq("reconnect-code"), anyString())).thenReturn(youtubeToken("reconnected-access", "reconnected-refresh"));
        OAuthStartResponse reconnectStart = startYouTubeOAuth();
        CreatorPlatformProfile reconnected = callbackService.handleCallback(
                SocialPlatform.YOUTUBE, "reconnect-code", reconnectStart.state(), null);
        assertEquals(profile.getId(), reconnected.getId());
        assertEquals(SocialConnectionStatus.CONNECTED, reconnected.getConnectionStatus());
        assertEquals(OAuthTransactionStatus.SUCCEEDED,
                transactionRepository.findById(hashState(reconnectStart.state())).orElseThrow().getStatus());
        assertFalse(credentialRepository.findById(profile.getId()).orElseThrow()
                .getRefreshTokenCiphertext().isBlank());
    }

    @Test
    void concurrentFirstTimeCallbacksForSameAccountCreateOneConnection() throws Exception {
        String firstState = createPendingOAuthState();
        String secondState = createPendingOAuthState();
        CyclicBarrier providerIdentityBarrier = new CyclicBarrier(2);
        CountDownLatch bothIdentityRequestsEntered = new CountDownLatch(2);
        CountDownLatch creatorFenceHeld = new CountDownLatch(1);
        CountDownLatch releaseCreatorFence = new CountDownLatch(1);

        when(tokenClient.exchangeAuthorizationCode(eq(SocialPlatform.YOUTUBE), anyString(), anyString()))
                .thenAnswer(invocation -> youtubeToken(
                        "access-" + invocation.getArgument(1),
                        "refresh-" + invocation.getArgument(1)));
        when(identityClient.fetchIdentity(eq(SocialPlatform.YOUTUBE), anyString())).thenAnswer(invocation -> {
            bothIdentityRequestsEntered.countDown();
            providerIdentityBarrier.await(10, TimeUnit.SECONDS);
            return identity("same-first-time-channel");
        });

        ExecutorService workers = Executors.newFixedThreadPool(3);
        Future<?> creatorFenceHolder = workers.submit(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    creatorProfileRepository.findByIdForUpdate(creator.getId()).orElseThrow();
                    creatorFenceHeld.countDown();
                    try {
                        assertTrue(releaseCreatorFence.await(15, TimeUnit.SECONDS));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(exception);
                    }
                }));
        try {
            assertTrue(creatorFenceHeld.await(5, TimeUnit.SECONDS));
            Future<CallbackOutcome> firstCallback = workers.submit(() -> attemptCallback(firstState,
                    "first-time-code-a"));
            Future<CallbackOutcome> secondCallback = workers.submit(() -> attemptCallback(secondState,
                    "first-time-code-b"));

            assertTrue(bothIdentityRequestsEntered.await(10, TimeUnit.SECONDS));
            assertTrue(awaitDatabaseLockWaiters(2, 4),
                    "both persistence transactions should be blocked on the same creator fence");
            releaseCreatorFence.countDown();

            CallbackOutcome firstOutcome = collectCallbackOutcome(firstCallback);
            CallbackOutcome secondOutcome = collectCallbackOutcome(secondCallback);
            creatorFenceHolder.get(10, TimeUnit.SECONDS);
            int profileCount = jdbc.queryForObject(
                    "select count(*) from creator_platform_profiles "
                            + "where platform = 'YOUTUBE' and provider_account_id = ?",
                    Integer.class, "same-first-time-channel");
            int credentialCount = jdbc.queryForObject(
                    "select count(*) from creator_platform_credentials c "
                            + "join creator_platform_profiles p "
                            + "on p.id = c.creator_platform_profile_id "
                            + "where p.platform = 'YOUTUBE' and p.provider_account_id = ?",
                    Integer.class, "same-first-time-channel");
            int connectedProfileCount = jdbc.queryForObject(
                    "select count(*) from creator_platform_profiles "
                            + "where platform = 'YOUTUBE' and provider_account_id = ? "
                            + "and connection_status = 'CONNECTED'",
                    Integer.class, "same-first-time-channel");
            int expectedOwnerCount = jdbc.queryForObject(
                    "select count(*) from creator_platform_profiles "
                            + "where platform = 'YOUTUBE' and provider_account_id = ? "
                            + "and creator_profile_id = ?",
                    Integer.class, "same-first-time-channel", creator.getId());
            int activeCredentialCount = jdbc.queryForObject(
                    "select count(*) from creator_platform_credentials c "
                            + "join creator_platform_profiles p "
                            + "on p.id = c.creator_platform_profile_id "
                            + "where p.platform = 'YOUTUBE' and p.provider_account_id = ? "
                            + "and c.credential_status = 'ACTIVE'",
                    Integer.class, "same-first-time-channel");
            String firstStatus = transactionStatus(firstState);
            String secondStatus = transactionStatus(secondState);
            String diagnosis = "callback outcomes {first=" + describeOutcome(firstOutcome)
                    + ", second=" + describeOutcome(secondOutcome) + "}; final database state {profiles="
                    + profileCount + ", credentials=" + credentialCount + ", connectedProfiles="
                    + connectedProfileCount + ", expectedOwnerMatches=" + expectedOwnerCount
                    + ", activeCredentials=" + activeCredentialCount + ", transactionStatuses=["
                    + firstStatus + ", " + secondStatus + "]}";

            assertEquals(1, (firstOutcome.successful() ? 1 : 0)
                    + (secondOutcome.successful() ? 1 : 0), diagnosis);
            assertEquals(1, (firstOutcome.successful() ? 0 : 1)
                    + (secondOutcome.successful() ? 0 : 1), diagnosis);
            assertTrue(isExpectedDuplicateRejection(firstOutcome)
                    || isExpectedDuplicateRejection(secondOutcome), diagnosis);
            assertEquals(1, profileCount, diagnosis);
            assertEquals(1, credentialCount, diagnosis);
            assertEquals(1, connectedProfileCount, diagnosis);
            assertEquals(1, expectedOwnerCount, diagnosis);
            assertEquals(1, activeCredentialCount, diagnosis);
            assertTrue(("SUCCEEDED".equals(firstStatus) && "FAILED".equals(secondStatus))
                    || ("FAILED".equals(firstStatus) && "SUCCEEDED".equals(secondStatus)), diagnosis);
        } finally {
            releaseCreatorFence.countDown();
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void lockTimeoutDoesNotPartiallyDisconnectAccount() throws Exception {
        profile = createYouTubeProfile("lock-timeout-channel");
        credentialService.saveTokens(profile, "access", "refresh",
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        String pendingState = UUID.randomUUID().toString().replace("-", "").repeat(2);
        transactionRepository.saveAndFlush(new SocialOAuthTransaction(pendingState, user.getId(), category.getId(),
                SocialPlatform.YOUTUBE, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5), "test-verifier"));

        CountDownLatch credentialLocked = new CountDownLatch(1);
        CountDownLatch releaseCredential = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Future<?> holder = worker.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            credentialRepository.findByIdForUpdate(profile.getId()).orElseThrow();
            credentialLocked.countDown();
            try {
                assertTrue(releaseCredential.await(12, TimeUnit.SECONDS));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }));
        try {
            assertTrue(credentialLocked.await(5, TimeUnit.SECONDS));
            runAsCreator(() -> assertThrows(RuntimeException.class,
                    () -> disconnectService.disconnect(profile.getId())));
            releaseCredential.countDown();
            holder.get(10, TimeUnit.SECONDS);
            assertEquals(SocialConnectionStatus.CONNECTED,
                    profileRepository.findById(profile.getId()).orElseThrow().getConnectionStatus());
            assertTrue(credentialRepository.findById(profile.getId()).isPresent());
            assertEquals(OAuthTransactionStatus.PENDING,
                    transactionRepository.findById(pendingState).orElseThrow().getStatus());
        } finally {
            releaseCredential.countDown();
            worker.shutdownNow();
            worker.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private boolean awaitDatabaseLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname = current_database() "
                            + "and wait_event_type = 'Lock'", Integer.class);
            if (waiting != null && waiting > 0) return true;
            Thread.sleep(25);
        }
        return false;
    }

    private boolean awaitDatabaseLockWaiters(int minimum, long timeoutSeconds)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname = current_database() "
                            + "and wait_event_type = 'Lock'", Integer.class);
            if (waiting != null && waiting >= minimum) return true;
            Thread.sleep(25);
        }
        return false;
    }

    private CallbackOutcome attemptCallback(String state, String code) {
        try {
            callbackService.handleCallback(SocialPlatform.YOUTUBE, code, state, null);
            return new CallbackOutcome(true, null);
        } catch (Throwable failure) {
            return new CallbackOutcome(false, failure);
        }
    }

    private CallbackOutcome collectCallbackOutcome(Future<CallbackOutcome> callback) {
        try {
            return callback.get(20, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new CallbackOutcome(false, exception);
        } catch (ExecutionException | TimeoutException exception) {
            return new CallbackOutcome(false, exception);
        }
    }

    private String transactionStatus(String state) {
        return transactionRepository.findById(hashState(state))
                .map(transaction -> transaction.getStatus().name())
                .orElse("MISSING");
    }

    private static String describeOutcome(CallbackOutcome outcome) {
        if (outcome.successful()) return "success";
        StringBuilder types = new StringBuilder();
        Throwable failure = outcome.failure();
        int depth = 0;
        while (failure != null && depth++ < 8) {
            if (!types.isEmpty()) types.append(" -> ");
            types.append(failure.getClass().getSimpleName());
            failure = failure.getCause();
        }
        return "failure(" + types + ")";
    }

    private static boolean isExpectedDuplicateRejection(CallbackOutcome outcome) {
        Throwable failure = outcome.failure();
        while (failure != null) {
            if (failure instanceof SocialOAuthActionRequiredException) return true;
            failure = failure.getCause();
        }
        return false;
    }

    private void assertDisposablePostgresDatasource() throws SQLException {
        assertNotNull(jdbc.getDataSource());
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("17."));
            assertEquals(TEST_DATABASE_NAME, connection.getCatalog());
        }
    }

    private CreatorPlatformProfile createYouTubeProfile(String accountId) {
        CreatorPlatformProfile created = profileRepository.saveAndFlush(new CreatorPlatformProfile(
                creator, category, SocialPlatform.YOUTUBE, "channel-user",
                "https://www.youtube.com/channel/" + accountId));
        created.setProviderAccountId(accountId);
        created.setOwnershipVerifiedAt(OffsetDateTime.now(ZoneOffset.UTC));
        created.setConnectionStatus(SocialConnectionStatus.CONNECTED);
        return profileRepository.saveAndFlush(created);
    }

    private String createProcessingTransaction() {
        String hash = UUID.randomUUID().toString().replace("-", "").repeat(2);
        transactionRepository.saveAndFlush(new SocialOAuthTransaction(hash, user.getId(), category.getId(),
                SocialPlatform.YOUTUBE, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5), "test-verifier"));
        int changed = transactionRepository.consumePendingState(hash, user.getId());
        assertEquals(1, changed);
        return hash;
    }

    private String createPendingOAuthState() {
        byte[] randomState = new byte[32];
        new SecureRandom().nextBytes(randomState);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(randomState);
        transactionRepository.saveAndFlush(new SocialOAuthTransaction(hashState(state), user.getId(),
                category.getId(), SocialPlatform.YOUTUBE,
                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5), "test-verifier"));
        return state;
    }

    private boolean callbackSucceedsOrNeedsAction(String state, String code) {
        try {
            callbackService.handleCallback(SocialPlatform.YOUTUBE, code, state, null);
            return true;
        } catch (SocialOAuthActionRequiredException rejected) {
            return false;
        }
    }

    private OAuthStartResponse startYouTubeOAuth() {
        return runAsCreatorResult(() -> oauthService.createAuthorizationRequest(
                SocialPlatform.YOUTUBE, category.getId()));
    }

    private SocialOAuthCallbackContext callbackContext(String hash) {
        return new SocialOAuthCallbackContext(user.getId(), category.getId(),
                SocialPlatform.YOUTUBE, "test-verifier", hash);
    }

    private static SocialProviderIdentity identity(String accountId) {
        return new SocialProviderIdentity(accountId, "channel-user",
                "https://www.youtube.com/channel/" + accountId, 42L, false);
    }

    private static OAuthTokenResponse youtubeToken(String access, String refresh) {
        return new OAuthTokenResponse(access, refresh, 3600L,
                "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null);
    }

    private static String hashState(String state) {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(state.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void runAsCreator(Runnable runnable) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getId().toString(), "",
                        List.of(new SimpleGrantedAuthority("ROLE_CREATOR"))));
        try { runnable.run(); } finally { SecurityContextHolder.clearContext(); }
    }

    private <T> T runAsCreatorResult(java.util.concurrent.Callable<T> callable) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getId().toString(), "",
                        List.of(new SimpleGrantedAuthority("ROLE_CREATOR"))));
        try { return callable.call(); }
        catch (Exception exception) { throw new RuntimeException(exception); }
        finally { SecurityContextHolder.clearContext(); }
    }

    private record CallbackOutcome(boolean successful, Throwable failure) { }
}
