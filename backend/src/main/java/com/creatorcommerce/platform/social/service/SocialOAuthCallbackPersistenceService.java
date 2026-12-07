
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.category.repository.CategoryRepository;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.repository.CreatorProfileCategoryRepository;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Set;

@Service
public class SocialOAuthCallbackPersistenceService {

    private final CreatorProfileRepository creatorProfileRepository;
    private final CreatorProfileCategoryRepository creatorProfileCategoryRepository;
    private final CategoryRepository categoryRepository;
    private final CreatorPlatformProfileRepository platformProfileRepository;
    private final CreatorPlatformCredentialRepository credentialRepository;
    private final SocialOAuthTransactionRepository transactionRepository;
    private final SocialCredentialService credentialService;
    private final SocialOAuthService socialOAuthService;

    public SocialOAuthCallbackPersistenceService(
            CreatorProfileRepository creatorProfileRepository,
            CreatorProfileCategoryRepository creatorProfileCategoryRepository,
            CategoryRepository categoryRepository,
            CreatorPlatformProfileRepository platformProfileRepository,
            CreatorPlatformCredentialRepository credentialRepository,
            SocialOAuthTransactionRepository transactionRepository,
            SocialCredentialService credentialService,
            SocialOAuthService socialOAuthService
    ) {
        this.creatorProfileRepository = creatorProfileRepository;
        this.creatorProfileCategoryRepository = creatorProfileCategoryRepository;
        this.categoryRepository = categoryRepository;
        this.platformProfileRepository = platformProfileRepository;
        this.credentialRepository = credentialRepository;
        this.transactionRepository = transactionRepository;
        this.credentialService = credentialService;
        this.socialOAuthService = socialOAuthService;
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
        if (context.platform() == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram integration is not available in this release.");
        }

        if (context.platform() == SocialPlatform.YOUTUBE
                && !hasRequiredYouTubeScope(tokenResponse.scope())) {
            throw new SocialOAuthActionRequiredException(
                    "Google did not confirm YouTube read access. Restart the connection and grant the requested YouTube permission."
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
        CreatorPlatformProfile profile = platformProfileRepository
                .findByPlatformAndProviderAccountId(
                        context.platform(),
                        identity.providerAccountId()
                )
                .orElse(null);

        CreatorPlatformCredential existingCredential = null;
        if (profile != null) {
            // The initial lookup only discovers the profile ID. Lock the existing
            // credential and social profile before taking the creator fence.
            existingCredential = credentialRepository.findByIdForUpdate(profile.getId())
                    .orElse(null);
            profile = platformProfileRepository.findByIdForUpdate(profile.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Social profile is no longer available."));
            if (profile.getPlatform() != context.platform()
                    || !identity.providerAccountId().equals(profile.getProviderAccountId())) {
                throw new IllegalStateException(
                        "Social profile changed while the connection was being processed.");
            }
        }

        creatorProfile = creatorProfileRepository.findByIdForUpdate(creatorProfile.getId())
                .filter(locked -> locked.getUser() != null
                        && context.userId().equals(locked.getUser().getId()))
                .orElseThrow(() -> new IllegalStateException(
                        "Creator profile is no longer available."));

        if (profile != null
                && !profile.getCreatorProfile().getId()
                .equals(creatorProfile.getId())) {
            throw new IllegalStateException(
                    "This social account is already connected to another creator."
            );
        }

        if (profile == null
                && platformProfileRepository.findByPlatformAndProviderAccountId(
                        context.platform(), identity.providerAccountId()).isPresent()) {
            // A matching profile appeared while this callback waited for the
            // creator fence. Do not acquire credential/profile locks in reverse order.
            throw new SocialOAuthActionRequiredException(
                    "This social account changed during authorization. Start a new connection.");
        }

        // Disconnect takes the same creator fence before cancelling open
        // transactions. Recheck PROCESSING before persisting any connection state.
        boolean transactionStillProcessing = transactionRepository.findById(context.stateHash())
                .filter(transaction -> transaction.getUserId().equals(context.userId())
                        && transaction.getPlatform() == context.platform()
                        && transaction.getStatus() == OAuthTransactionStatus.PROCESSING)
                .isPresent();
        if (!transactionStillProcessing) {
            throw new IllegalStateException("OAuth transaction is no longer active.");
        }

        Category category = categoryRepository
                .findAllByIdInAndActiveTrue(Set.of(context.categoryId()))
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Selected category is inactive or invalid."));

        boolean categoryStillSelected = creatorProfileCategoryRepository
                .findAllByCreatorProfileId(creatorProfile.getId())
                .stream()
                .map(CreatorProfileCategory::getCategory)
                .anyMatch(selected -> selected.getId().equals(category.getId()));
        if (!categoryStillSelected) {
            throw new IllegalStateException(
                    "The selected category is no longer assigned to this creator.");
        }

        if (context.platform() == SocialPlatform.YOUTUBE
                && !hasStoredRefreshToken(existingCredential)
                && (tokenResponse.refreshToken() == null
                || tokenResponse.refreshToken().isBlank())) {
            throw new SocialOAuthActionRequiredException(
                    "Google did not return a refresh token required for offline access. Grant consent and retry the connection.");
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

        // Keep credential/profile persistence and OAuth success atomic. If either
        // operation fails, the transaction rolls back and the callback marks it failed.
        socialOAuthService.completeTransaction(
                context.stateHash(),
                OAuthTransactionStatus.SUCCEEDED
        );

        return savedProfile;
    }

    private boolean hasRequiredYouTubeScope(String scopeValue) {
        return scopeValue != null
                && !scopeValue.isBlank()
                && Arrays.stream(scopeValue.trim().split("\\s+"))
                        .anyMatch("https://www.googleapis.com/auth/youtube.readonly"::equals);
    }

    private boolean hasStoredRefreshToken(
            CreatorPlatformCredential credential) {
        return credential != null
                && credential.getRefreshTokenCiphertext() != null
                && !credential.getRefreshTokenCiphertext().isBlank()
                && credential.getCredentialStatus()
                != CreatorPlatformCredential.CredentialStatus.INVALID
                && credential.getCredentialStatus()
                != CreatorPlatformCredential.CredentialStatus.REVOKED;
    }
}
