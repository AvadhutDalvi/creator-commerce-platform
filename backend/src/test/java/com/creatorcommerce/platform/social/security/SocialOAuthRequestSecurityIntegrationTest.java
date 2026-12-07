package com.creatorcommerce.platform.social.security;

import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.entity.SocialOAuthTransaction;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import com.creatorcommerce.platform.social.service.SocialOAuthAuthorizationUrlBuilder;
import com.creatorcommerce.platform.social.service.SocialOAuthTokenExchangeClient;
import com.creatorcommerce.platform.social.service.SocialProviderIdentityClient;
import com.creatorcommerce.platform.social.service.SocialCredentialService;
import com.creatorcommerce.platform.social.service.TokenEncryptionService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Request-level security tests backed only by this class's disposable PostgreSQL container. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class SocialOAuthRequestSecurityIntegrationTest {

    private static final String DATABASE_NAME = "social_security_it";
    private static final String DATABASE_USERNAME = "security_it_"
            + UUID.randomUUID().toString().replace("-", "");
    private static final String DATABASE_PASSWORD = UUID.randomUUID()
            + UUID.randomUUID().toString() + UUID.randomUUID();
    private static final String TEST_JWT_KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);
    private static final String TEST_ENCRYPTION_KEY = Base64.getEncoder()
            .encodeToString(new byte[32]);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName(DATABASE_NAME)
            .withUsername(DATABASE_USERNAME)
            .withPassword(DATABASE_PASSWORD);

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("jwt.secret", () -> TEST_JWT_KEY);
        properties.add("jwt.expiration-ms", () -> 600_000L);
        properties.add("social.token-encryption-key", () -> TEST_ENCRYPTION_KEY);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CreatorProfileRepository creatorProfileRepository;
    @Autowired private CreatorProfileCategoryRepository creatorCategoryRepository;
    @Autowired private CreatorPlatformProfileRepository profileRepository;
    @Autowired private CreatorPlatformCredentialRepository credentialRepository;
    @Autowired private SocialOAuthTransactionRepository transactionRepository;
    @Autowired private SocialCredentialService credentialService;
    @Autowired private JwtService jwtService;

    @MockitoBean private SocialOAuthAuthorizationUrlBuilder urlBuilder;
    @MockitoBean private SocialOAuthTokenExchangeClient tokenClient;
    @MockitoBean private SocialProviderIdentityClient identityClient;
    @MockitoBean private TokenEncryptionService encryptionService;

    private User creatorUser;
    private CreatorProfile creatorProfile;
    private Category category;
    private JsonMapper jsonMapper;

    @BeforeEach
    void createFixtureAndAssertDatasourceIsolation() throws SQLException {
        assertDisposablePostgresDatasource();
        jsonMapper = JsonMapper.builder().build();
        when(encryptionService.encrypt(anyString())).thenReturn("test-ciphertext");
        when(encryptionService.decrypt(anyString())).thenReturn("test-code-verifier");
        when(urlBuilder.buildAuthorizationUrl(any(), anyString(), anyString(),
                anyString(), anyBoolean())).thenReturn("https://accounts.google.test/authorize");

        category = categoryRepository.findAllByActiveTrueOrderByNameAsc().stream()
                .filter(candidate -> "technology".equals(candidate.getSlug()))
                .findFirst().orElseThrow();
        creatorUser = createUser(UserRole.CREATOR, "security-creator");
        creatorProfile = createCreatorProfile(creatorUser);
    }

    @Test
    void unauthenticatedOAuthDisconnectAndAccountCollectionRequestsAreRejected() throws Exception {
        assertEquals(401, mockMvc.perform(post("/api/social/oauth/youtube/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody()))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(delete("/api/social/accounts/{id}", UUID.randomUUID()))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(get("/api/social/accounts"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void creatorListsOnlyTheirOwnYouTubeAccountsWithoutCredentialFields() throws Exception {
        CreatorPlatformProfile ownAccount = createConnectedYouTubeProfile(
                creatorProfile, "creator-a-list-channel");
        ownAccount.setFollowerCount(123L);
        ownAccount.setVerified(true);
        ownAccount = profileRepository.saveAndFlush(ownAccount);
        createConnectedInstagramProfile(creatorProfile, "disabled-instagram-account");

        User otherCreatorUser = createUser(UserRole.CREATOR, "security-list-creator-b");
        CreatorProfile otherCreatorProfile = createCreatorProfile(otherCreatorUser);
        createConnectedYouTubeProfile(otherCreatorProfile, "creator-b-list-channel");

        String token = jwtService.generateToken(creatorUser);
        MvcResult result = mockMvc.perform(get("/api/social/accounts")
                        .header("Authorization", "Bearer " + token)
                        .param("creatorId", otherCreatorProfile.getId().toString()))
                .andReturn();

        assertEquals(200, result.getResponse().getStatus(),
                result.getResponse().getContentAsString());
        JsonNode response = jsonMapper.readTree(result.getResponse().getContentAsString());
        JsonNode accounts = response.path("data");
        assertTrue(response.path("success").asBoolean());
        assertEquals(1, accounts.size());
        JsonNode account = accounts.get(0);
        assertEquals(ownAccount.getId().toString(), account.path("profileId").asString());
        assertEquals("YOUTUBE", account.path("platform").asString());
        assertEquals("channel-user", account.path("platformUsername").asString());
        assertEquals("https://www.youtube.com/channel/creator-a-list-channel",
                account.path("profileUrl").asString());
        assertEquals(123, account.path("followerCount").asInt());
        assertTrue(account.path("verified").asBoolean());
        assertEquals("CONNECTED", account.path("connectionStatus").asString());

        String serialized = result.getResponse().getContentAsString().toLowerCase();
        for (String forbidden : List.of("accesstoken", "refreshtoken", "ciphertext",
                "keyversion", "credentialstatus", "provideraccountid", "codeverifier")) {
            assertFalse(serialized.contains(forbidden),
                    "Response must not contain " + forbidden);
        }
        assertFalse(serialized.contains("creator-b-list-channel"));
    }

    @Test
    void creatorWithNoSocialAccountsReceivesAnEmptyList() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/social/accounts")
                        .header("Authorization", "Bearer " + jwtService.generateToken(creatorUser)))
                .andReturn();

        assertEquals(200, result.getResponse().getStatus(),
                result.getResponse().getContentAsString());
        JsonNode response = jsonMapper.readTree(result.getResponse().getContentAsString());
        assertTrue(response.path("success").asBoolean());
        assertTrue(response.path("data").isArray());
        assertEquals(0, response.path("data").size());
    }

    @Test
    void creatorListIncludesDisconnectedYouTubeMetadataButNotInstagram() throws Exception {
        CreatorPlatformProfile disconnected = createDisconnectedYouTubeProfile(
                creatorProfile, "disconnected-youtube-channel");
        createConnectedInstagramProfile(creatorProfile, "disabled-instagram-list-channel");

        MvcResult result = mockMvc.perform(get("/api/social/accounts")
                        .header("Authorization", "Bearer " + jwtService.generateToken(creatorUser)))
                .andReturn();

        assertEquals(200, result.getResponse().getStatus(),
                result.getResponse().getContentAsString());
        JsonNode accounts = jsonMapper.readTree(result.getResponse().getContentAsString())
                .path("data");
        assertEquals(1, accounts.size());
        assertEquals(disconnected.getId().toString(), accounts.get(0).path("profileId").asString());
        assertEquals("DISCONNECTED", accounts.get(0).path("connectionStatus").asString());
        assertEquals("YOUTUBE", accounts.get(0).path("platform").asString());
    }

    @Test
    void malformedExpiredAndRolelessTokensAreRejectedByTheJwtFilter() throws Exception {
        String malformed = "not-a-signed-jwt";
        String expired = new JwtService(TEST_JWT_KEY, -60_000L).generateToken(creatorUser);
        String roleless = rolelessToken(creatorUser.getId());

        for (String token : List.of(malformed, expired, roleless)) {
            assertEquals(401, mockMvc.perform(post("/api/social/oauth/youtube/start")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(startBody()))
                    .andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(urlBuilder);
    }

    @Test
    void authenticatedBusinessOwnerCannotUseCreatorOnlyOAuthOrDisconnect() throws Exception {
        CreatorPlatformProfile ownProfile = createConnectedYouTubeProfile(
                creatorProfile, "creator-a-role-channel");
        User businessOwner = createUser(UserRole.BUSINESS_OWNER, "security-business");
        String token = jwtService.generateToken(businessOwner);

        MvcResult deniedStart = mockMvc.perform(post("/api/social/oauth/youtube/start")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody()))
                .andReturn();
        assertEquals(403, deniedStart.getResponse().getStatus(), deniedStart.getResponse().getContentAsString());
        MvcResult deniedDelete = mockMvc.perform(delete("/api/social/accounts/{id}", ownProfile.getId())
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertEquals(403, deniedDelete.getResponse().getStatus(), deniedDelete.getResponse().getContentAsString());
        assertEquals(403, mockMvc.perform(get("/api/social/accounts")
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus());

        assertEquals(SocialConnectionStatus.CONNECTED,
                profileRepository.findById(ownProfile.getId()).orElseThrow().getConnectionStatus());
        assertTrue(credentialRepository.findById(ownProfile.getId()).isPresent());
        verifyNoInteractions(urlBuilder);
    }

    @Test
    void creatorCanStartYouTubeOAuthAndInstagramIsRejected() throws Exception {
        String token = jwtService.generateToken(creatorUser);
        MvcResult youtubeResult = mockMvc.perform(post("/api/social/oauth/youtube/start")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody()))
                .andReturn();

        assertEquals(200, youtubeResult.getResponse().getStatus(), youtubeResult.getResponse().getContentAsString());
        JsonNode response = jsonMapper.readTree(youtubeResult.getResponse().getContentAsString());
        assertTrue(response.path("success").asBoolean());
        assertEquals(SocialPlatform.YOUTUBE.name(), response.path("data").path("platform").asString());
        verify(urlBuilder).buildAuthorizationUrl(eq(SocialPlatform.YOUTUBE),
                anyString(), anyString(), eq("S256"), eq(true));

        clearInvocations(urlBuilder, tokenClient, identityClient);
        MvcResult instagramResult = mockMvc.perform(post("/api/social/oauth/instagram/start")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody()))
                .andReturn();

        assertEquals(409, instagramResult.getResponse().getStatus());
        assertTrue(instagramResult.getResponse().getContentAsString()
                .contains("Instagram integration is not available in this release."));
        verifyNoInteractions(urlBuilder, tokenClient, identityClient);
    }

    @Test
    void callbackRejectsMissingInvalidAndExpiredStateBeforeProviderExchange() throws Exception {
        assertEquals(400, mockMvc.perform(get("/api/social/oauth/youtube/callback"))
                .andReturn().getResponse().getStatus());
        assertEquals(400, mockMvc.perform(get("/api/social/oauth/youtube/callback")
                        .param("code", "authorization-code-marker")
                        .param("state", "invalid-state"))
                .andReturn().getResponse().getStatus());

        String expiredState = randomState();
        String expiredHash = hashState(expiredState);
        transactionRepository.saveAndFlush(new SocialOAuthTransaction(
                expiredHash, creatorUser.getId(), category.getId(), SocialPlatform.YOUTUBE,
                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10), "test-verifier-ciphertext"));
        OffsetDateTime expiredCreatedAt = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(2);
        OffsetDateTime expiredAt = expiredCreatedAt.plusMinutes(1);
        jdbc.update("UPDATE social_oauth_transactions SET created_at = ?, expires_at = ? "
                        + "WHERE state_hash = ?",
                expiredCreatedAt, expiredAt, expiredHash);
        MvcResult expiredResult = mockMvc.perform(get("/api/social/oauth/youtube/callback")
                        .param("code", "authorization-code-marker")
                        .param("state", expiredState))
                .andReturn();

        assertEquals(400, expiredResult.getResponse().getStatus(), expiredResult.getResponse().getContentAsString());
        assertEquals(OAuthTransactionStatus.EXPIRED,
                transactionRepository.findById(expiredHash).orElseThrow().getStatus());
        verifyNoInteractions(tokenClient, identityClient);
        assertFalse(expiredResult.getResponse().getContentAsString()
                .contains("authorization-code-marker"));
    }

    @Test
    void callbackStateIsSingleUseThroughHttpAndResponseContainsNoCredentials() throws Exception {
        String jwt = jwtService.generateToken(creatorUser);
        MvcResult start = mockMvc.perform(post("/api/social/oauth/youtube/start")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody()))
                .andReturn();
        assertEquals(200, start.getResponse().getStatus(), start.getResponse().getContentAsString());
        String state = jsonMapper.readTree(start.getResponse().getContentAsString())
                .path("data").path("state").asString();
        assertFalse(state.isBlank());

        when(tokenClient.exchangeAuthorizationCode(eq(SocialPlatform.YOUTUBE),
                eq("safe-code-marker"), anyString()))
                .thenReturn(new OAuthTokenResponse("access-token-marker",
                        "refresh-token-marker", 3600L,
                        "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null));
        when(identityClient.fetchIdentity(SocialPlatform.YOUTUBE, "access-token-marker"))
                .thenReturn(new com.creatorcommerce.platform.social.dto.SocialProviderIdentity(
                        "security-callback-channel", "safe-channel",
                        "https://www.youtube.com/channel/security-callback-channel", 15L, false));

        MvcResult firstCallback = mockMvc.perform(get("/api/social/oauth/youtube/callback")
                        .param("code", "safe-code-marker")
                        .param("state", state))
                .andReturn();
        assertEquals(200, firstCallback.getResponse().getStatus(), firstCallback.getResponse().getContentAsString());
        String callbackBody = firstCallback.getResponse().getContentAsString();
        assertFalse(callbackBody.contains("safe-code-marker"));
        assertFalse(callbackBody.contains("access-token-marker"));
        assertFalse(callbackBody.contains("refresh-token-marker"));

        MvcResult replay = mockMvc.perform(get("/api/social/oauth/youtube/callback")
                        .param("code", "safe-code-marker")
                        .param("state", state))
                .andReturn();
        assertEquals(400, replay.getResponse().getStatus());
        String stateHash = hashState(state);
        assertEquals(OAuthTransactionStatus.SUCCEEDED,
                transactionRepository.findById(stateHash).orElseThrow().getStatus());
        CreatorPlatformProfile connected = profileRepository
                .findByPlatformAndProviderAccountId(SocialPlatform.YOUTUBE,
                        "security-callback-channel").orElseThrow();
        assertEquals(SocialConnectionStatus.CONNECTED, connected.getConnectionStatus());
        assertTrue(credentialRepository.findById(connected.getId()).isPresent());
        verify(tokenClient, times(1)).exchangeAuthorizationCode(
                eq(SocialPlatform.YOUTUBE), eq("safe-code-marker"), anyString());
        verify(identityClient, times(1)).fetchIdentity(
                SocialPlatform.YOUTUBE, "access-token-marker");
    }

    @Test
    void creatorCannotDisconnectForeignProfileAndOwnerCanStillDisconnectIt() throws Exception {
        CreatorPlatformProfile creatorAProfile = createConnectedYouTubeProfile(
                creatorProfile, "creator-a-owned-channel");
        User creatorBUser = createUser(UserRole.CREATOR, "security-creator-b");
        CreatorProfile creatorBProfile = createCreatorProfile(creatorBUser);
        CreatorPlatformProfile creatorBAccount = createConnectedYouTubeProfile(
                creatorBProfile, "creator-b-owned-channel");

        String creatorAToken = jwtService.generateToken(creatorUser);
        String creatorBToken = jwtService.generateToken(creatorBUser);
        MvcResult foreignDelete = mockMvc.perform(delete(
                        "/api/social/accounts/{id}", creatorBAccount.getId())
                        .header("Authorization", "Bearer " + creatorAToken))
                .andReturn();
        MvcResult missingDelete = mockMvc.perform(delete(
                        "/api/social/accounts/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer " + creatorAToken))
                .andReturn();

        assertEquals(404, foreignDelete.getResponse().getStatus());
        assertEquals(404, missingDelete.getResponse().getStatus());
        assertEquals(jsonMapper.readTree(missingDelete.getResponse().getContentAsString())
                        .path("message").asString(),
                jsonMapper.readTree(foreignDelete.getResponse().getContentAsString())
                        .path("message").asString());
        assertFalse(foreignDelete.getResponse().getContentAsString()
                .contains(creatorBAccount.getId().toString()));
        assertEquals(SocialConnectionStatus.CONNECTED,
                profileRepository.findById(creatorBAccount.getId()).orElseThrow()
                        .getConnectionStatus());
        assertTrue(credentialRepository.findById(creatorBAccount.getId()).isPresent());

        assertEquals(200, mockMvc.perform(delete(
                        "/api/social/accounts/{id}", creatorAProfile.getId())
                        .header("Authorization", "Bearer " + creatorAToken))
                .andReturn().getResponse().getStatus());
        assertEquals(200, mockMvc.perform(delete(
                        "/api/social/accounts/{id}", creatorBAccount.getId())
                        .header("Authorization", "Bearer " + creatorBToken))
                .andReturn().getResponse().getStatus());
        assertEquals(SocialConnectionStatus.DISCONNECTED,
                profileRepository.findById(creatorBAccount.getId()).orElseThrow()
                        .getConnectionStatus());
        assertTrue(credentialRepository.findById(creatorBAccount.getId()).isEmpty());
    }

    @Test
    void businessOwnerCannotListSocialAccounts() throws Exception {
        User businessOwner = createUser(
                UserRole.BUSINESS_OWNER,
                "security-business-owner-list"
        );

        String token = jwtService.generateToken(businessOwner);

        MvcResult result = mockMvc.perform(get("/api/social/accounts")
                        .header("Authorization", "Bearer " + token))
                .andReturn();

        assertEquals(403, result.getResponse().getStatus(),
                result.getResponse().getContentAsString());
    }

    private User createUser(UserRole role, String emailPrefix) {
        return userRepository.saveAndFlush(new User("Security Test User",
                emailPrefix + "-" + UUID.randomUUID() + "@example.test",
                "test-password-hash", role));
    }

    private CreatorProfile createCreatorProfile(User owner) {
        CreatorProfile profile = creatorProfileRepository.saveAndFlush(new CreatorProfile(
                owner, "creator" + UUID.randomUUID().toString().replace("-", ""),
                null, null, null, "technology"));
        creatorCategoryRepository.saveAndFlush(new CreatorProfileCategory(profile, category));
        return profile;
    }

    private CreatorPlatformProfile createConnectedYouTubeProfile(
            CreatorProfile owner, String accountId) {
        CreatorPlatformProfile profile = profileRepository.saveAndFlush(
                new CreatorPlatformProfile(owner, category, SocialPlatform.YOUTUBE,
                        "channel-user", "https://www.youtube.com/channel/" + accountId));
        profile.setProviderAccountId(accountId);
        profile.setOwnershipVerifiedAt(OffsetDateTime.now(ZoneOffset.UTC));
        profile.setConnectionStatus(SocialConnectionStatus.CONNECTED);
        profile = profileRepository.saveAndFlush(profile);
        credentialService.saveTokens(profile, "test-access-token", "test-refresh-token",
                OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                new String[]{"https://www.googleapis.com/auth/youtube.readonly"});
        return profile;
    }

    private CreatorPlatformProfile createDisconnectedYouTubeProfile(
            CreatorProfile owner, String accountId) {
        CreatorPlatformProfile profile = new CreatorPlatformProfile(
                owner, category, SocialPlatform.YOUTUBE,
                "disconnected-channel", "https://www.youtube.com/channel/" + accountId);
        profile.setProviderAccountId(accountId);
        profile.setOwnershipVerifiedAt(OffsetDateTime.now(ZoneOffset.UTC));
        profile.setConnectionStatus(SocialConnectionStatus.DISCONNECTED);
        return profileRepository.saveAndFlush(profile);
    }

    private CreatorPlatformProfile createConnectedInstagramProfile(
            CreatorProfile owner, String accountId) {
        CreatorPlatformProfile profile = new CreatorPlatformProfile(
                owner, category, SocialPlatform.INSTAGRAM,
                "legacy-instagram", "https://www.instagram.com/legacy-instagram/");
        profile.setProviderAccountId(accountId);
        profile.setOwnershipVerifiedAt(OffsetDateTime.now(ZoneOffset.UTC));
        profile.setConnectionStatus(SocialConnectionStatus.CONNECTED);
        return profileRepository.saveAndFlush(profile);
    }

    private String startBody() {
        return "{\"categoryId\":\"" + category.getId() + "\"}";
    }

    private String rolelessToken(UUID userId) {
        Date now = new Date();
        return Jwts.builder()
                .subject("roleless@example.test")
                .claim("userId", userId.toString())
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 60_000L))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_KEY)))
                .compact();
    }

    private String randomState() {
        byte[] random = new byte[32];
        new java.security.SecureRandom().nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private static String hashState(String state) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(state.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void assertDisposablePostgresDatasource() throws SQLException {
        assertNotNull(jdbc.getDataSource());
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("17."));
            assertEquals(DATABASE_NAME, connection.getCatalog());
        }
    }
}
