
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
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;

@Service
public class SocialOAuthCallbackPersistenceService {

    private final CreatorProfileRepository creatorProfileRepository;
    private final CreatorProfileCategoryRepository creatorProfileCategoryRepository;
    private final CategoryRepository categoryRepository;
    private final CreatorPlatformProfileRepository platformProfileRepository;
    private final SocialCredentialService credentialService;

    public SocialOAuthCallbackPersistenceService(
            CreatorProfileRepository creatorProfileRepository,
            CreatorProfileCategoryRepository creatorProfileCategoryRepository,
            CategoryRepository categoryRepository,
            CreatorPlatformProfileRepository platformProfileRepository,
            SocialCredentialService credentialService
    ) {
        this.creatorProfileRepository = creatorProfileRepository;
        this.creatorProfileCategoryRepository = creatorProfileCategoryRepository;
        this.categoryRepository = categoryRepository;
        this.platformProfileRepository = platformProfileRepository;
        this.credentialService = credentialService;
    }

    @Transactional
    public CreatorPlatformProfile persistConnection(
            SocialOAuthCallbackContext context,
            SocialProviderIdentity identity,
            OAuthTokenResponse tokenResponse
    ) {
        if (context == null || identity == null || tokenResponse == null) {
            throw new IllegalArgumentException(
                    "OAuth callback data must not be null."
            );
        }

        if (identity.providerAccountId() == null
                || identity.providerAccountId().isBlank()
                || identity.username() == null
                || identity.username().isBlank()
                || identity.profileUrl() == null
                || identity.profileUrl().isBlank()) {
            throw new IllegalArgumentException(
                    "Provider identity is incomplete."
            );
        }

        if (tokenResponse.accessToken() == null
                || tokenResponse.accessToken().isBlank()) {
            throw new IllegalArgumentException(
                    "Provider access token is missing."
            );
        }

        if (tokenResponse.expiresIn() != null
                && tokenResponse.expiresIn() <= 0) {
            throw new IllegalArgumentException(
                    "Provider token expiry is invalid."
            );
        }

        CreatorProfile creatorProfile = creatorProfileRepository
                .findByUserId(context.userId())
                .orElseThrow(() ->
                        new IllegalStateException("Creator profile not found.")
                );

        Category category = categoryRepository
                .findAllByIdInAndActiveTrue(Set.of(context.categoryId()))
                .stream()
                .findFirst()
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Selected category is inactive or invalid."
                        )
                );

        boolean categoryStillSelected =
                creatorProfileCategoryRepository
                        .findAllByCreatorProfileId(creatorProfile.getId())
                        .stream()
                        .map(CreatorProfileCategory::getCategory)
                        .anyMatch(selected ->
                                selected.getId().equals(category.getId())
                        );

        if (!categoryStillSelected) {
            throw new IllegalStateException(
                    "The selected category is no longer assigned to this creator."
            );
        }

        CreatorPlatformProfile profile = platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        context.platform(),
                        identity.providerAccountId()
                )
                .orElse(null);

        if (profile != null
                && !profile.getCreatorProfile().getId()
                .equals(creatorProfile.getId())) {
            throw new IllegalStateException(
                    "This social account is already connected to another creator."
            );
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (profile == null) {
            profile = new CreatorPlatformProfile(
                    creatorProfile,
                    category,
                    context.platform(),
                    identity.username(),
                    identity.profileUrl()
            );
        } else {
            profile.setCategory(category);
            profile.setPlatformUsername(identity.username());
            profile.setProfileUrl(identity.profileUrl());
        }

        profile.setProviderAccountId(identity.providerAccountId());
        profile.setFollowerCount(identity.followerCount());
        profile.setVerified(identity.providerVerified());
        profile.setConnectionStatus(SocialConnectionStatus.CONNECTED);
        profile.setOwnershipVerifiedAt(now);
        profile.setLastSyncedAt(now);

        CreatorPlatformProfile savedProfile =
                platformProfileRepository.save(profile);

        OffsetDateTime tokenExpiresAt =
                tokenResponse.expiresIn() == null
                        ? null
                        : now.plusSeconds(tokenResponse.expiresIn());

        String[] grantedScopes =
                tokenResponse.scope() == null
                        || tokenResponse.scope().isBlank()
                        ? new String[0]
                        : tokenResponse.scope().trim().split("\\s+");

        credentialService.saveTokens(
                savedProfile,
                tokenResponse.accessToken(),
                tokenResponse.refreshToken(),
                tokenExpiresAt,
                grantedScopes
        );

        return savedProfile;
    }
}
