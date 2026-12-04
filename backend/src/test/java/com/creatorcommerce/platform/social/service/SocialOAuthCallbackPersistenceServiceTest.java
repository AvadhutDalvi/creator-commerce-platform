
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
    private SocialCredentialService credentialService;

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
                credentialService
        );

        userId = UUID.randomUUID();
        categoryId = UUID.randomUUID();
        creatorProfileId = UUID.randomUUID();

        creatorProfile = mock(CreatorProfile.class);
        category = mock(Category.class);

        lenient().when(creatorProfile.getId()).thenReturn(creatorProfileId);
        lenient().when(category.getId()).thenReturn(categoryId);

        context = new SocialOAuthCallbackContext(
                userId,
                categoryId,
                SocialPlatform.INSTAGRAM,
                "test-verifier",
                "a".repeat(64)
        );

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
                "instagram_business_basic",
                "Bearer",
                null
        );

        lenient().when(creatorProfileRepository.findByUserId(userId))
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
                                SocialPlatform.INSTAGRAM,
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
        assertEquals(SocialPlatform.INSTAGRAM, savedProfile.getPlatform());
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
                aryEq(new String[]{"instagram_business_basic"})
        );
    }

    @Test
    void shouldUpdateExistingSocialConnection() {
        CreatorPlatformProfile existingProfile =
                new CreatorPlatformProfile(
                        creatorProfile,
                        category,
                        SocialPlatform.INSTAGRAM,
                        "old_username",
                        "https://www.instagram.com/old_username/"
                );

        when(platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        SocialPlatform.INSTAGRAM,
                        identity.providerAccountId()
                ))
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
        verify(credentialService).saveTokens(
                eq(savedProfile),
                eq("access-token"),
                eq("refresh-token"),
                any(OffsetDateTime.class),
                aryEq(new String[]{"instagram_business_basic"})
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
                        SocialPlatform.INSTAGRAM,
                        "another_creator",
                        "https://www.instagram.com/another_creator/"
                );

        when(platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        SocialPlatform.INSTAGRAM,
                        identity.providerAccountId()
                ))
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
                        "instagram_business_basic",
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
                        "instagram_business_basic",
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
    void shouldSaveEmptyScopesWhenProviderDoesNotReturnScopes() {
        OAuthTokenResponse responseWithoutScopes =
                new OAuthTokenResponse(
                        "access-token",
                        null,
                        null,
                        null,
                        "Bearer",
                        null
                );

        CreatorPlatformProfile savedProfile =
                persistenceService.persistConnection(
                        context,
                        identity,
                        responseWithoutScopes
                );

        assertNotNull(savedProfile);

        verify(credentialService).saveTokens(
                eq(savedProfile),
                eq("access-token"),
                isNull(),
                isNull(),
                aryEq(new String[0])
        );
    }
}
