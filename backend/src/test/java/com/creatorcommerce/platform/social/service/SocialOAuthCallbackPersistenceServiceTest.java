
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class SocialOAuthCallbackPersistenceServiceTest {

    @Mock
    private CreatorProfileRepository creatorProfileRepository;

    @Mock
    private CreatorProfileCategoryRepository creatorProfileCategoryRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private CreatorPlatformProfileRepository platformProfileRepository;

    @Mock
    private CreatorPlatformCredentialRepository credentialRepository;

    @Mock
    private SocialOAuthTransactionRepository transactionRepository;

    @Mock
    private SocialCredentialService credentialService;

    @Mock
    private SocialOAuthService socialOAuthService;

    private SocialOAuthCallbackPersistenceService persistenceService;

    private UUID userId;
    private UUID categoryId;
    private UUID creatorProfileId;

    private CreatorProfile creatorProfile;
    private Category category;

    private SocialOAuthCallbackContext context;
    private SocialProviderIdentity identity;
    private OAuthTokenResponse tokenResponse;

    @BeforeEach
    void setUp() {
        persistenceService = new SocialOAuthCallbackPersistenceService(
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                platformProfileRepository,
                credentialRepository,
                transactionRepository,
                credentialService,
                socialOAuthService
        );

        userId = UUID.randomUUID();
        categoryId = UUID.randomUUID();
        creatorProfileId = UUID.randomUUID();

        creatorProfile = mock(CreatorProfile.class);
        User creatorOwner = mock(User.class);
        lenient().when(creatorOwner.getId()).thenReturn(userId);
        lenient().when(creatorProfile.getUser()).thenReturn(creatorOwner);
        category = mock(Category.class);

        lenient().when(creatorProfile.getId()).thenReturn(creatorProfileId);
        lenient().when(category.getId()).thenReturn(categoryId);

        context = new SocialOAuthCallbackContext(
                userId,
                categoryId,
                SocialPlatform.YOUTUBE,
                "test-verifier",
                "a".repeat(64)
        );
        stubProcessingTransaction(context);

        identity = new SocialProviderIdentity(
                "instagram-account-123",
                "test_creator",
                "https://www.instagram.com/test_creator/",
                12500L,
                false
        );

        tokenResponse = new OAuthTokenResponse(
                "access-token",
                "refresh-token",
                3600L,
                "https://www.googleapis.com/auth/youtube.readonly",
                "Bearer",
                null
        );

        lenient().when(creatorProfileRepository.findByUserId(userId))
                .thenReturn(Optional.of(creatorProfile));
        lenient().when(creatorProfileRepository.findByIdForUpdate(creatorProfileId))
                .thenReturn(Optional.of(creatorProfile));

        lenient().when(categoryRepository.findAllByIdInAndActiveTrue(Set.of(categoryId)))
                .thenReturn(List.of(category));

        CreatorProfileCategory selectedCategory =
                mock(CreatorProfileCategory.class);

        lenient().when(selectedCategory.getCategory()).thenReturn(category);

        lenient().when(creatorProfileCategoryRepository
                        .findAllByCreatorProfileId(creatorProfileId))
                .thenReturn(List.of(selectedCategory));

        lenient().when(platformProfileRepository
                        .findByPlatformAndProviderAccountId(
                                SocialPlatform.YOUTUBE,
                                identity.providerAccountId()
                        ))
                .thenReturn(Optional.empty());

        lenient().when(platformProfileRepository.save(any(CreatorPlatformProfile.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void shouldCreateNewSocialConnectionSuccessfully() {
        CreatorPlatformProfile savedProfile =
                persistenceService.persistConnection(
                        context,
                        identity,
                        tokenResponse
                );

        assertNotNull(savedProfile);
        assertEquals(SocialPlatform.YOUTUBE, savedProfile.getPlatform());
        assertEquals("test_creator", savedProfile.getPlatformUsername());
        assertEquals("instagram-account-123",
                savedProfile.getProviderAccountId());
        assertEquals(12500L, savedProfile.getFollowerCount());
        assertFalse(savedProfile.isVerified());
        assertEquals(
                SocialConnectionStatus.CONNECTED,
                savedProfile.getConnectionStatus()
        );
        assertNotNull(savedProfile.getOwnershipVerifiedAt());
        assertNotNull(savedProfile.getLastSyncedAt());

        verify(platformProfileRepository).save(any(CreatorPlatformProfile.class));

        verify(credentialService).saveTokens(
                eq(savedProfile),
                eq("access-token"),
                eq("refresh-token"),
                any(OffsetDateTime.class),
                aryEq(new String[]{"https://www.googleapis.com/auth/youtube.readonly"})
        );
        verify(socialOAuthService).completeTransaction(
                context.stateHash(),
                OAuthTransactionStatus.SUCCEEDED
        );
    }

    @Test
    void shouldUpdateExistingSocialConnection() {
        CreatorPlatformProfile existingProfile =
                new CreatorPlatformProfile(
                        creatorProfile,
                        category,
                        SocialPlatform.YOUTUBE,
                        "old_username",
                        "https://www.instagram.com/old_username/"
                );
        ReflectionTestUtils.setField(existingProfile, "id", UUID.randomUUID());
        existingProfile.setProviderAccountId(identity.providerAccountId());

        when(platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        SocialPlatform.YOUTUBE,
                        identity.providerAccountId()
                ))
                .thenReturn(Optional.of(existingProfile));
        when(platformProfileRepository.findByIdForUpdate(existingProfile.getId()))
                .thenReturn(Optional.of(existingProfile));

        CreatorPlatformProfile savedProfile =
                persistenceService.persistConnection(
                        context,
                        identity,
                        tokenResponse
                );

        assertSame(existingProfile, savedProfile);
        assertEquals("test_creator", savedProfile.getPlatformUsername());
        assertEquals(
                "https://www.instagram.com/test_creator/",
                savedProfile.getProfileUrl()
        );
        assertEquals(
                SocialConnectionStatus.CONNECTED,
                savedProfile.getConnectionStatus()
        );

        verify(platformProfileRepository).save(existingProfile);
        InOrder callbackLockOrder = inOrder(
                credentialRepository, platformProfileRepository, creatorProfileRepository);
        callbackLockOrder.verify(credentialRepository).findByIdForUpdate(existingProfile.getId());
        callbackLockOrder.verify(platformProfileRepository).findByIdForUpdate(existingProfile.getId());
        callbackLockOrder.verify(creatorProfileRepository).findByIdForUpdate(creatorProfileId);
        verify(credentialService).saveTokens(
                eq(savedProfile),
                eq("access-token"),
                eq("refresh-token"),
                any(OffsetDateTime.class),
                aryEq(new String[]{"https://www.googleapis.com/auth/youtube.readonly"})
        );
    }

    @Test
    void shouldRejectAccountAlreadyLinkedToAnotherCreator() {
        CreatorProfile anotherCreator = mock(CreatorProfile.class);

        when(anotherCreator.getId()).thenReturn(UUID.randomUUID());

        CreatorPlatformProfile existingProfile =
                new CreatorPlatformProfile(
                        anotherCreator,
                        category,
                        SocialPlatform.YOUTUBE,
                        "another_creator",
                        "https://www.instagram.com/another_creator/"
                );
        ReflectionTestUtils.setField(existingProfile, "id", UUID.randomUUID());
        existingProfile.setProviderAccountId(identity.providerAccountId());

        when(platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        SocialPlatform.YOUTUBE,
                        identity.providerAccountId()
                ))
                .thenReturn(Optional.of(existingProfile));
        when(platformProfileRepository.findByIdForUpdate(existingProfile.getId()))
                .thenReturn(Optional.of(existingProfile));

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        tokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));

        verifyNoInteractions(credentialService);
    }

    @Test
    void shouldRejectCategoryThatIsNoLongerSelected() {
        when(creatorProfileCategoryRepository
                .findAllByCreatorProfileId(creatorProfileId))
                .thenReturn(List.of());

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        tokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));

        verifyNoInteractions(credentialService);
    }

    @Test
    void shouldRejectInactiveCategory() {
        when(categoryRepository.findAllByIdInAndActiveTrue(Set.of(categoryId)))
                .thenReturn(List.of());

        assertThrows(
                IllegalStateException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        tokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));
    }

    @Test
    void shouldRejectNullCallbackData() {
        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        null,
                        identity,
                        tokenResponse
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        context,
                        null,
                        tokenResponse
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        null
                )
        );
    }

    @Test
    void shouldRejectIncompleteProviderIdentity() {
        SocialProviderIdentity invalidIdentity =
                new SocialProviderIdentity(
                        "",
                        "test_creator",
                        "https://www.instagram.com/test_creator/",
                        12500L,
                        false
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        context,
                        invalidIdentity,
                        tokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));
    }

    @Test
    void shouldRejectMissingAccessToken() {
        OAuthTokenResponse invalidTokenResponse =
                new OAuthTokenResponse(
                        " ",
                        "refresh-token",
                        3600L,
                        "https://www.googleapis.com/auth/youtube.readonly",
                        "Bearer",
                        null
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        invalidTokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));
    }

    @Test
    void shouldRejectInvalidTokenExpiry() {
        OAuthTokenResponse invalidTokenResponse =
                new OAuthTokenResponse(
                        "access-token",
                        "refresh-token",
                        0L,
                        "https://www.googleapis.com/auth/youtube.readonly",
                        "Bearer",
                        null
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> persistenceService.persistConnection(
                        context,
                        identity,
                        invalidTokenResponse
                )
        );

        verify(platformProfileRepository, never())
                .save(any(CreatorPlatformProfile.class));
    }

    @Test
    void refusesInstagramPersistenceBeforeDatabaseAccess() {
        SocialOAuthCallbackContext instagramContext = new SocialOAuthCallbackContext(
                userId, categoryId, SocialPlatform.INSTAGRAM,
                "test-verifier", "b".repeat(64));

        assertThrows(ResourceConflictException.class, () ->
                persistenceService.persistConnection(
                        instagramContext, identity, tokenResponse));

        verifyNoInteractions(creatorProfileRepository,
                creatorProfileCategoryRepository, categoryRepository,
                platformProfileRepository, credentialRepository,
                transactionRepository, credentialService, socialOAuthService);
    }

    @Test
    void shouldPersistYouTubeConnectionOnlyWhenRequiredScopeIsConfirmed() {
        SocialOAuthCallbackContext youtubeContext = new SocialOAuthCallbackContext(
                userId,
                categoryId,
                SocialPlatform.YOUTUBE,
                "test-verifier",
                "c".repeat(64)
        );
        stubProcessingTransaction(youtubeContext);
        SocialProviderIdentity youtubeIdentity = new SocialProviderIdentity(
                "youtube-channel-123",
                "test-channel",
                "https://www.youtube.com/channel/youtube-channel-123",
                2000L,
                false
        );
        OAuthTokenResponse youtubeTokenResponse = new OAuthTokenResponse(
                "youtube-access-token",
                "youtube-refresh-token",
                3600L,
                "https://www.googleapis.com/auth/youtube.readonly",
                "Bearer",
                null
        );

        CreatorPlatformProfile savedProfile = persistenceService.persistConnection(
                youtubeContext,
                youtubeIdentity,
                youtubeTokenResponse
        );

        assertEquals(SocialPlatform.YOUTUBE, savedProfile.getPlatform());
        assertEquals(SocialConnectionStatus.CONNECTED, savedProfile.getConnectionStatus());
        verify(credentialService).saveTokens(
                eq(savedProfile),
                eq("youtube-access-token"),
                eq("youtube-refresh-token"),
                any(OffsetDateTime.class),
                aryEq(new String[]{"https://www.googleapis.com/auth/youtube.readonly"})
        );
        verify(socialOAuthService).completeTransaction(
                youtubeContext.stateHash(),
                OAuthTransactionStatus.SUCCEEDED
        );
    }

    @Test
    void shouldReuseDisconnectedYouTubeProfileWhenFreshRefreshTokenIsReturned() {
        SocialOAuthCallbackContext youtubeContext = youtubeContext("g");
        SocialProviderIdentity youtubeIdentity = youtubeIdentity();
        CreatorPlatformProfile disconnectedProfile = youtubeProfile(youtubeIdentity);
        disconnectedProfile.setConnectionStatus(SocialConnectionStatus.DISCONNECTED);
        when(platformProfileRepository.findByPlatformAndProviderAccountId(
                SocialPlatform.YOUTUBE, youtubeIdentity.providerAccountId()))
                .thenReturn(Optional.of(disconnectedProfile));
        when(platformProfileRepository.findByIdForUpdate(disconnectedProfile.getId()))
                .thenReturn(Optional.of(disconnectedProfile));
        when(credentialRepository.findByIdForUpdate(disconnectedProfile.getId()))
                .thenReturn(Optional.empty());
        OAuthTokenResponse tokens = new OAuthTokenResponse(
                "new-youtube-access", "new-youtube-refresh", 3600L,
                "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null);

        CreatorPlatformProfile result = persistenceService.persistConnection(
                youtubeContext, youtubeIdentity, tokens);

        assertSame(disconnectedProfile, result);
        assertEquals(SocialConnectionStatus.CONNECTED, result.getConnectionStatus());
        verify(platformProfileRepository).save(disconnectedProfile);
        verify(credentialService).saveTokens(
                eq(disconnectedProfile), eq("new-youtube-access"),
                eq("new-youtube-refresh"), any(OffsetDateTime.class),
                aryEq(new String[]{"https://www.googleapis.com/auth/youtube.readonly"}));
    }

    @Test
    void shouldRejectReconnectWithoutAnyUsableRefreshTokenBeforeChangingProfile() {
        SocialOAuthCallbackContext youtubeContext = youtubeContext("h");
        SocialProviderIdentity youtubeIdentity = youtubeIdentity();
        CreatorPlatformProfile disconnectedProfile = youtubeProfile(youtubeIdentity);
        disconnectedProfile.setConnectionStatus(SocialConnectionStatus.DISCONNECTED);
        when(platformProfileRepository.findByPlatformAndProviderAccountId(
                SocialPlatform.YOUTUBE, youtubeIdentity.providerAccountId()))
                .thenReturn(Optional.of(disconnectedProfile));
        when(platformProfileRepository.findByIdForUpdate(disconnectedProfile.getId()))
                .thenReturn(Optional.of(disconnectedProfile));
        when(credentialRepository.findByIdForUpdate(disconnectedProfile.getId()))
                .thenReturn(Optional.empty());
        OAuthTokenResponse tokens = new OAuthTokenResponse(
                "new-youtube-access", null, 3600L,
                "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null);

        assertThrows(SocialOAuthActionRequiredException.class,
                () -> persistenceService.persistConnection(
                        youtubeContext, youtubeIdentity, tokens));

        assertEquals(SocialConnectionStatus.DISCONNECTED,
                disconnectedProfile.getConnectionStatus());
        verify(platformProfileRepository, never()).save(any());
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
        verify(socialOAuthService, never()).completeTransaction(anyString(), any());
    }

    @Test
    void shouldPreserveStoredYouTubeRefreshTokenWhenOrdinaryUpdateOmitsIt() {
        SocialOAuthCallbackContext youtubeContext = youtubeContext("i");
        SocialProviderIdentity youtubeIdentity = youtubeIdentity();
        CreatorPlatformProfile existingProfile = youtubeProfile(youtubeIdentity);
        CreatorPlatformCredential existingCredential = mock(CreatorPlatformCredential.class);
        when(existingCredential.getRefreshTokenCiphertext()).thenReturn("refresh-ciphertext");
        when(existingCredential.getCredentialStatus())
                .thenReturn(CreatorPlatformCredential.CredentialStatus.ACTIVE);
        when(platformProfileRepository.findByPlatformAndProviderAccountId(
                SocialPlatform.YOUTUBE, youtubeIdentity.providerAccountId()))
                .thenReturn(Optional.of(existingProfile));
        when(platformProfileRepository.findByIdForUpdate(existingProfile.getId()))
                .thenReturn(Optional.of(existingProfile));
        when(credentialRepository.findByIdForUpdate(existingProfile.getId()))
                .thenReturn(Optional.of(existingCredential));
        OAuthTokenResponse tokens = new OAuthTokenResponse(
                "updated-youtube-access", null, 3600L,
                "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null);

        persistenceService.persistConnection(youtubeContext, youtubeIdentity, tokens);

        verify(credentialService).saveTokens(
                eq(existingProfile), eq("updated-youtube-access"), isNull(),
                any(OffsetDateTime.class), any(String[].class));
    }

    @Test
    void shouldRejectYouTubeConnectionWhenScopeIsMissingBeforePersistence() {
        SocialOAuthCallbackContext youtubeContext = new SocialOAuthCallbackContext(
                userId,
                categoryId,
                SocialPlatform.YOUTUBE,
                "test-verifier",
                "d".repeat(64)
        );
        stubProcessingTransaction(youtubeContext);
        OAuthTokenResponse missingScope = new OAuthTokenResponse(
                "youtube-access-token",
                "youtube-refresh-token",
                3600L,
                null,
                "Bearer",
                null
        );

        SocialOAuthActionRequiredException exception = assertThrows(
                SocialOAuthActionRequiredException.class,
                () -> persistenceService.persistConnection(
                        youtubeContext,
                        identity,
                        missingScope
                )
        );

        assertTrue(exception.getMessage().contains("did not confirm YouTube read access"));
        verifyNoInteractions(
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                platformProfileRepository,
                credentialService,
                socialOAuthService
        );
    }

    @Test
    void shouldRejectMalformedYouTubeScopeBeforePersistence() {
        SocialOAuthCallbackContext youtubeContext = new SocialOAuthCallbackContext(
                userId,
                categoryId,
                SocialPlatform.YOUTUBE,
                "test-verifier",
                "e".repeat(64)
        );
        stubProcessingTransaction(youtubeContext);
        OAuthTokenResponse malformedScope = new OAuthTokenResponse(
                "youtube-access-token",
                "youtube-refresh-token",
                3600L,
                "https://www.googleapis.com/auth/youtube.readonly-extra",
                "Bearer",
                null
        );

        assertThrows(
                SocialOAuthActionRequiredException.class,
                () -> persistenceService.persistConnection(
                        youtubeContext,
                        identity,
                        malformedScope
                )
        );

        verifyNoInteractions(
                creatorProfileRepository,
                creatorProfileCategoryRepository,
                categoryRepository,
                platformProfileRepository,
                credentialService,
                socialOAuthService
        );
    }

    @Test
    void cancelledCallbackCannotPersistCredentialsOrConnectedProfile() {
        SocialOAuthCallbackContext youtubeContext = new SocialOAuthCallbackContext(
                userId, categoryId, SocialPlatform.YOUTUBE,
                "test-verifier", "f".repeat(64));
        com.creatorcommerce.platform.social.entity.SocialOAuthTransaction cancelled =
                new com.creatorcommerce.platform.social.entity.SocialOAuthTransaction(
                        youtubeContext.stateHash(), userId, categoryId,
                        SocialPlatform.YOUTUBE, OffsetDateTime.now().plusMinutes(5),
                        "encrypted-verifier");
        cancelled.markCompleted(OAuthTransactionStatus.CANCELLED);
        when(transactionRepository.findById(youtubeContext.stateHash()))
                .thenReturn(Optional.of(cancelled));
        OAuthTokenResponse youtubeTokens = new OAuthTokenResponse(
                "youtube-access-token", "youtube-refresh-token", 3600L,
                "https://www.googleapis.com/auth/youtube.readonly", "Bearer", null);
        SocialProviderIdentity youtubeIdentity = new SocialProviderIdentity(
                "youtube-channel-123", "test-channel",
                "https://www.youtube.com/channel/youtube-channel-123", 2000L, false);

        assertThrows(IllegalStateException.class, () -> persistenceService.persistConnection(
                youtubeContext, youtubeIdentity, youtubeTokens));
        verify(platformProfileRepository, never()).save(any(CreatorPlatformProfile.class));
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
        verifyNoInteractions(socialOAuthService);
    }

    private void stubProcessingTransaction(SocialOAuthCallbackContext callbackContext) {
        com.creatorcommerce.platform.social.entity.SocialOAuthTransaction processing =
                new com.creatorcommerce.platform.social.entity.SocialOAuthTransaction(
                        callbackContext.stateHash(), callbackContext.userId(),
                        callbackContext.categoryId(), callbackContext.platform(),
                        OffsetDateTime.now().plusMinutes(5), "encrypted-verifier");
        processing.markProcessing();
        lenient().when(transactionRepository.findById(callbackContext.stateHash()))
                .thenReturn(Optional.of(processing));
    }

    private SocialOAuthCallbackContext youtubeContext(String stateHashMarker) {
        SocialOAuthCallbackContext youtubeContext = new SocialOAuthCallbackContext(
                userId, categoryId, SocialPlatform.YOUTUBE,
                "test-verifier", stateHashMarker.repeat(64));
        stubProcessingTransaction(youtubeContext);
        return youtubeContext;
    }

    private SocialProviderIdentity youtubeIdentity() {
        return new SocialProviderIdentity(
                "youtube-channel-123", "test-channel",
                "https://www.youtube.com/channel/youtube-channel-123", 2000L, false);
    }

    private CreatorPlatformProfile youtubeProfile(SocialProviderIdentity youtubeIdentity) {
        CreatorPlatformProfile profile = new CreatorPlatformProfile(
                creatorProfile, category, SocialPlatform.YOUTUBE,
                youtubeIdentity.username(), youtubeIdentity.profileUrl());
        ReflectionTestUtils.setField(profile, "id", UUID.randomUUID());
        profile.setProviderAccountId(youtubeIdentity.providerAccountId());
        return profile;
    }
}
