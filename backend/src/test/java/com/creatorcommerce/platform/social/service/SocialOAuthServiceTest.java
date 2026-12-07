package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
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
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.entity.SocialOAuthTransaction;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SocialOAuthServiceTest {

    private UserRepository userRepository;
    private CreatorProfileRepository creatorProfileRepository;
    private CreatorProfileCategoryRepository creatorProfileCategoryRepository;
    private CategoryRepository categoryRepository;
    private SocialOAuthTransactionRepository transactionRepository;
    private CreatorPlatformCredentialRepository credentialRepository;
    private CreatorPlatformProfileRepository platformProfileRepository;
    private TokenEncryptionService tokenEncryptionService;
    private SocialOAuthAuthorizationUrlBuilder authorizationUrlBuilder;

    private SocialOAuthService service;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();

        userRepository = mock(UserRepository.class);
        creatorProfileRepository = mock(CreatorProfileRepository.class);
        creatorProfileCategoryRepository =
                mock(CreatorProfileCategoryRepository.class);
        categoryRepository = mock(CategoryRepository.class);
        transactionRepository =
                mock(SocialOAuthTransactionRepository.class);
        credentialRepository = mock(CreatorPlatformCredentialRepository.class);
        platformProfileRepository = mock(CreatorPlatformProfileRepository.class);
        tokenEncryptionService = mock(TokenEncryptionService.class);
        authorizationUrlBuilder =
                mock(SocialOAuthAuthorizationUrlBuilder.class);

        service = new SocialOAuthService(
                userRepository,
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                transactionRepository,
                credentialRepository,
                platformProfileRepository,
                tokenEncryptionService,
                authorizationUrlBuilder
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsNullPlatform() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.createAuthorizationRequest(
                        null, UUID.randomUUID()
                )
        );

        verifyNoInteractions(
                userRepository,
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                transactionRepository,
                credentialRepository,
                platformProfileRepository,
                tokenEncryptionService,
                authorizationUrlBuilder
        );
    }

    @Test
    void rejectsNullCategory() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.createAuthorizationRequest(
                        SocialPlatform.YOUTUBE, null
                )
        );

        verifyNoInteractions(
                userRepository,
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                transactionRepository,
                credentialRepository,
                platformProfileRepository,
                tokenEncryptionService,
                authorizationUrlBuilder
        );
    }

    @Test
    void rejectsInstagramInitiationBeforeAuthenticationOrPersistence() {
        assertThrows(ResourceConflictException.class, () ->
                service.createAuthorizationRequest(
                        SocialPlatform.INSTAGRAM, UUID.randomUUID()));

        verifyNoInteractions(userRepository, creatorProfileRepository,
                creatorProfileCategoryRepository, categoryRepository,
                transactionRepository, credentialRepository,
                platformProfileRepository, tokenEncryptionService,
                authorizationUrlBuilder);
    }

    @Test
    void rejectsUnauthenticatedRequest() {
        assertThrows(
                IllegalStateException.class,
                () -> service.createAuthorizationRequest(
                        SocialPlatform.YOUTUBE, UUID.randomUUID()
                )
        );

        verifyNoInteractions(
                userRepository,
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                transactionRepository,
                credentialRepository,
                platformProfileRepository,
                tokenEncryptionService,
                authorizationUrlBuilder
        );
    }

    @Test
    void firstTimeYouTubeAuthorizationRequestsConsentForRefreshToken() {
        assertYouTubeConsentDecision(List.of(), true);
    }

    @Test
    void reconnectWithoutUsableRefreshTokenRequestsConsent() {
        CreatorPlatformProfile disconnectedProfile =
                mock(CreatorPlatformProfile.class);
        when(disconnectedProfile.getId()).thenReturn(UUID.randomUUID());
        when(disconnectedProfile.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);

        assertYouTubeConsentDecision(List.of(disconnectedProfile), true);
    }

    @Test
    void existingUsableRefreshTokenDoesNotRequestUnnecessaryConsent() {
        UUID existingProfileId = UUID.randomUUID();
        CreatorPlatformProfile existingProfile =
                mock(CreatorPlatformProfile.class);
        when(existingProfile.getId()).thenReturn(existingProfileId);
        when(existingProfile.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);
        CreatorPlatformCredential existingCredential =
                mock(CreatorPlatformCredential.class);
        when(existingCredential.getRefreshTokenCiphertext())
                .thenReturn("encrypted-refresh-token");
        when(existingCredential.getCredentialStatus())
                .thenReturn(CreatorPlatformCredential.CredentialStatus.ACTIVE);
        when(credentialRepository.findById(existingProfileId))
                .thenReturn(Optional.of(existingCredential));

        assertYouTubeConsentDecision(List.of(existingProfile), false);
    }

    @Test
    void createsOAuthRequestWithHashedStateAndEncryptedPkceVerifier()
            throws Exception {

        UUID userId = UUID.randomUUID();
        UUID creatorProfileId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(), null, List.of()
                )
        );

        User user = new User(
                "Test Creator",
                "creator@example.com",
                "hashed-password",
                UserRole.CREATOR
        );

        CreatorProfile creatorProfile = mock(CreatorProfile.class);
        User creatorProfileOwner = mock(User.class);
        when(creatorProfileOwner.getId()).thenReturn(userId);
        when(creatorProfile.getUser()).thenReturn(creatorProfileOwner);
        Category category = mock(Category.class);
        CreatorProfileCategory selectedCategory =
                mock(CreatorProfileCategory.class);

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(creatorProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(creatorProfile));

        when(creatorProfile.getId()).thenReturn(creatorProfileId);
        when(creatorProfileRepository.findByIdForUpdate(creatorProfileId))
                .thenReturn(Optional.of(creatorProfile));

        when(creatorProfileCategoryRepository
                .findAllByCreatorProfileId(creatorProfileId))
                .thenReturn(List.of(selectedCategory));

        when(selectedCategory.getCategory()).thenReturn(category);
        when(category.getId()).thenReturn(categoryId);

        when(categoryRepository.findAllByIdInAndActiveTrue(Set.of(categoryId)))
                .thenReturn(List.of(category));

        when(tokenEncryptionService.encrypt(any(String.class)))
                .thenAnswer(invocation ->
                        "encrypted:" + invocation.getArgument(0));

        when(authorizationUrlBuilder.buildAuthorizationUrl(
                any(SocialPlatform.class),
                any(String.class),
                any(String.class),
                any(String.class),
                anyBoolean()
        )).thenReturn("https://example.test/oauth");

        OAuthStartResponse response =
                service.createAuthorizationRequest(
                        SocialPlatform.YOUTUBE, categoryId
                );

        var transactionCaptor =
                org.mockito.ArgumentCaptor.forClass(
                        SocialOAuthTransaction.class
                );

        verify(transactionRepository).save(transactionCaptor.capture());
        org.mockito.InOrder startOrder = inOrder(
                creatorProfileRepository, transactionRepository);
        startOrder.verify(creatorProfileRepository).findByIdForUpdate(creatorProfileId);
        startOrder.verify(transactionRepository).save(any(SocialOAuthTransaction.class));

        SocialOAuthTransaction saved = transactionCaptor.getValue();

        String expectedStateHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(
                        response.state().getBytes(StandardCharsets.UTF_8)
                )
        );

        var verifierCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);

        verify(tokenEncryptionService).encrypt(verifierCaptor.capture());

        String verifier = verifierCaptor.getValue();

        String expectedChallenge = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(
                                verifier.getBytes(StandardCharsets.US_ASCII)
                        )
                );

        assertEquals(SocialPlatform.YOUTUBE, response.platform());
        assertEquals("https://example.test/oauth", response.authorizationUrl());
        assertEquals("S256", response.codeChallengeMethod());
        assertEquals(expectedChallenge, response.codeChallenge());

        assertEquals(expectedStateHash, saved.getStateHash());
        assertNotEquals(response.state(), saved.getStateHash());

        assertEquals(userId, saved.getUserId());
        assertEquals(categoryId, saved.getCategoryId());
        assertEquals(OAuthTransactionStatus.PENDING, saved.getStatus());

        assertTrue(saved.getExpiresAt().isAfter(OffsetDateTime.now()));
        assertTrue(saved.getExpiresAt().isBefore(
                OffsetDateTime.now().plusMinutes(11)
        ));

        assertEquals(
                "encrypted:" + verifier,
                saved.getPkceVerifierCiphertext()
        );

        assertEquals(43, response.state().length());
        assertEquals(43, response.codeChallenge().length());
    }

    private void assertYouTubeConsentDecision(
            List<CreatorPlatformProfile> existingProfiles,
            boolean expectedConsent) {
        UUID userId = UUID.randomUUID();
        UUID creatorProfileId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(), null, List.of()
                )
        );

        User user = new User(
                "Test Creator", "consent-test@example.com", "hashed-password",
                UserRole.CREATOR);
        CreatorProfile creatorProfile = mock(CreatorProfile.class);
        User profileOwner = mock(User.class);
        when(profileOwner.getId()).thenReturn(userId);
        when(creatorProfile.getUser()).thenReturn(profileOwner);
        when(creatorProfile.getId()).thenReturn(creatorProfileId);
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(creatorProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(creatorProfile));
        when(creatorProfileRepository.findByIdForUpdate(creatorProfileId))
                .thenReturn(Optional.of(creatorProfile));
        when(platformProfileRepository.findAllByCreatorProfileId(creatorProfileId))
                .thenReturn(existingProfiles);

        Category category = mock(Category.class);
        when(category.getId()).thenReturn(categoryId);
        CreatorProfileCategory selectedCategory = mock(CreatorProfileCategory.class);
        when(selectedCategory.getCategory()).thenReturn(category);
        when(creatorProfileCategoryRepository.findAllByCreatorProfileId(creatorProfileId))
                .thenReturn(List.of(selectedCategory));
        when(categoryRepository.findAllByIdInAndActiveTrue(Set.of(categoryId)))
                .thenReturn(List.of(category));

        when(tokenEncryptionService.encrypt(any(String.class)))
                .thenReturn("encrypted-verifier");
        when(authorizationUrlBuilder.buildAuthorizationUrl(
                eq(SocialPlatform.YOUTUBE), any(String.class), any(String.class),
                eq("S256"), eq(expectedConsent)))
                .thenReturn("https://example.test/oauth");

        service.createAuthorizationRequest(SocialPlatform.YOUTUBE, categoryId);

        verify(authorizationUrlBuilder).buildAuthorizationUrl(
                eq(SocialPlatform.YOUTUBE), any(String.class), any(String.class),
                eq("S256"), eq(expectedConsent));
    }
    @Test
    void validCallbackStateIsConsumedAndReturnsContext() throws Exception {
        String state = "A".repeat(43);
        String stateHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(
                        state.getBytes(StandardCharsets.UTF_8)));

        UUID userId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        SocialOAuthTransaction transaction = new SocialOAuthTransaction(
                stateHash,
                userId,
                categoryId,
                SocialPlatform.YOUTUBE,
                OffsetDateTime.now().plusMinutes(5),
                "encrypted-verifier");

        when(transactionRepository.findById(stateHash))
                .thenReturn(Optional.of(transaction));
        when(transactionRepository.consumePendingState(stateHash, userId))
                .thenReturn(1);
        when(tokenEncryptionService.decrypt("encrypted-verifier"))
                .thenReturn("expected-verifier");

        var context = service.beginCallback(SocialPlatform.YOUTUBE, state);

        assertEquals(userId, context.userId());
        assertEquals(categoryId, context.categoryId());
        assertEquals(SocialPlatform.YOUTUBE, context.platform());
        assertEquals("expected-verifier", context.codeVerifier());

        verify(transactionRepository)
                .consumePendingState(stateHash, userId);
        verify(tokenEncryptionService).decrypt("encrypted-verifier");
    }

    @Test
    void rejectsCallbackWhenProviderDoesNotMatchTransaction() throws Exception {
        String state = "B".repeat(43);
        String stateHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(
                        state.getBytes(StandardCharsets.UTF_8)));

        SocialOAuthTransaction transaction = new SocialOAuthTransaction(
                stateHash,
                UUID.randomUUID(),
                UUID.randomUUID(),
                SocialPlatform.INSTAGRAM,
                OffsetDateTime.now().plusMinutes(5),
                "encrypted-verifier");

        when(transactionRepository.findById(stateHash))
                .thenReturn(Optional.of(transaction));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.beginCallback(SocialPlatform.YOUTUBE, state));

        verify(transactionRepository, never())
                .consumePendingState(anyString(), any(UUID.class));
        verifyNoInteractions(tokenEncryptionService);
    }

    @Test
    void rejectsCallbackWhenAtomicStateConsumptionFails() throws Exception {
        String state = "C".repeat(43);
        String stateHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(
                        state.getBytes(StandardCharsets.UTF_8)));

        UUID userId = UUID.randomUUID();

        SocialOAuthTransaction transaction = new SocialOAuthTransaction(
                stateHash,
                userId,
                UUID.randomUUID(),
                SocialPlatform.YOUTUBE,
                OffsetDateTime.now().plusMinutes(5),
                "encrypted-verifier");

        when(transactionRepository.findById(stateHash))
                .thenReturn(Optional.of(transaction));
        when(transactionRepository.consumePendingState(stateHash, userId))
                .thenReturn(0);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.beginCallback(SocialPlatform.YOUTUBE, state));

        verify(tokenEncryptionService, never()).decrypt(anyString());
    }

    @Test
    void completesTransactionSuccessfully() {
        String stateHash = "a".repeat(64);

        when(transactionRepository.completeProcessingTransaction(
                stateHash, OAuthTransactionStatus.SUCCEEDED.name()
        )).thenReturn(1);

        assertDoesNotThrow(() ->
                service.completeTransaction(
                        stateHash, OAuthTransactionStatus.SUCCEEDED
                )
        );

        verify(transactionRepository).completeProcessingTransaction(
                stateHash, "SUCCEEDED"
        );
    }

    @Test
    void acceptsAllValidTerminalStatuses() {
        String stateHash = "b".repeat(64);

        for (OAuthTransactionStatus status : List.of(
                OAuthTransactionStatus.SUCCEEDED,
                OAuthTransactionStatus.FAILED,
                OAuthTransactionStatus.EXPIRED,
                OAuthTransactionStatus.CANCELLED
        )) {
            when(transactionRepository.completeProcessingTransaction(
                    stateHash, status.name()
            )).thenReturn(1);

            assertDoesNotThrow(() ->
                    service.completeTransaction(stateHash, status)
            );
        }

        verify(transactionRepository, times(4))
                .completeProcessingTransaction(
                        eq(stateHash), anyString()
                );
    }

    @Test
    void rejectsInvalidStateHash() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.completeTransaction(
                        "invalid-hash", OAuthTransactionStatus.SUCCEEDED
                )
        );

        verifyNoInteractions(transactionRepository);
    }

    @Test
    void rejectsNonTerminalStatuses() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.completeTransaction(
                        "a".repeat(64), OAuthTransactionStatus.PENDING
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.completeTransaction(
                        "a".repeat(64), OAuthTransactionStatus.PROCESSING
                )
        );

        verifyNoInteractions(transactionRepository);
    }

    @Test
    void rejectsCompletionWhenNoProcessingTransactionWasUpdated() {
        String stateHash = "c".repeat(64);

        when(transactionRepository.completeProcessingTransaction(
                stateHash, OAuthTransactionStatus.SUCCEEDED.name()
        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,
                () -> service.completeTransaction(
                        stateHash, OAuthTransactionStatus.SUCCEEDED
                )
        );
    }
}
