package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.UUID;

/** Performs explicit provider refreshes serialized by the credential row lock. */
@Service
public class SocialTokenRefreshService {

    private static final Duration INSTAGRAM_REFRESH_MINIMUM_AGE = Duration.ofHours(24);
    private static final String INSTAGRAM_REQUIRED_SCOPE = "instagram_business_basic";

    public enum RefreshResult {
        REFRESHED,
        NOT_YET_ELIGIBLE,
        RETRY_LATER,
        CONFIGURATION_ERROR,
        INVALID_RESPONSE,
        REAUTHORIZATION_REQUIRED
    }

    private final CreatorPlatformCredentialRepository credentialRepository;
    private final TokenEncryptionService encryptionService;
    private final SocialOAuthTokenExchangeClient tokenClient;
    private final SocialCredentialService credentialService;

    public SocialTokenRefreshService(
            CreatorPlatformCredentialRepository credentialRepository,
            TokenEncryptionService encryptionService,
            SocialOAuthTokenExchangeClient tokenClient,
            SocialCredentialService credentialService) {
        this.credentialRepository = credentialRepository;
        this.encryptionService = encryptionService;
        this.tokenClient = tokenClient;
        this.credentialService = credentialService;
    }

    @Transactional(timeout = 15)
    public RefreshResult refreshCredential(UUID creatorPlatformProfileId) {
        if (creatorPlatformProfileId == null) {
            throw new IllegalArgumentException("Social profile ID is required.");
        }
        CreatorPlatformCredential credential = credentialRepository
                .findByIdForUpdate(creatorPlatformProfileId)
                .orElseThrow(() -> new IllegalArgumentException("Social credential was not found."));
        CreatorPlatformProfile profile = credential.getCreatorPlatformProfile();
        if (profile == null || profile.getId() == null) {
            throw new IllegalStateException("Social credential has no profile.");
        }
        if (profile.getPlatform() == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram integration is not available in this release.");
        }
        if (profile.getConnectionStatus() == SocialConnectionStatus.DISCONNECTED
                || profile.getConnectionStatus() == SocialConnectionStatus.REVOKED
                || credential.getCredentialStatus() == CreatorPlatformCredential.CredentialStatus.REVOKED) {
            throw new IllegalStateException("Social account is not eligible for token refresh.");
        }
        if (credential.getCredentialStatus() == CreatorPlatformCredential.CredentialStatus.INVALID) {
            markReauthorizationRequired(credential, profile,
                    CreatorPlatformCredential.CredentialStatus.INVALID);
            return RefreshResult.REAUTHORIZATION_REQUIRED;
        }

        SocialPlatform platform = profile.getPlatform();
        OffsetDateTime now = OffsetDateTime.now();
        boolean expired = credential.getTokenExpiresAt() == null
                || !credential.getTokenExpiresAt().isAfter(now);

        if (platform == SocialPlatform.INSTAGRAM) {
            if (!hasRequiredInstagramScope(credential.getGrantedScopes())) {
                markReauthorizationRequired(credential, profile,
                        expired ? CreatorPlatformCredential.CredentialStatus.INVALID
                                : CreatorPlatformCredential.CredentialStatus.REFRESH_REQUIRED);
                return RefreshResult.REAUTHORIZATION_REQUIRED;
            }
            if (expired) {
                markReauthorizationRequired(credential, profile,
                        CreatorPlatformCredential.CredentialStatus.INVALID);
                return RefreshResult.REAUTHORIZATION_REQUIRED;
            }
            OffsetDateTime tokenAgeAnchor = latestTimestamp(
                    credential.getCreatedAt(), credential.getLastRefreshedAt());
            if (tokenAgeAnchor == null
                    || tokenAgeAnchor.plus(INSTAGRAM_REFRESH_MINIMUM_AGE).isAfter(now)) {
                return RefreshResult.NOT_YET_ELIGIBLE;
            }
        } else if (platform == SocialPlatform.YOUTUBE) {
            if (!hasRefreshToken(credential)) {
                if (expired) {
                    markReauthorizationRequired(credential, profile,
                            CreatorPlatformCredential.CredentialStatus.INVALID);
                    return RefreshResult.REAUTHORIZATION_REQUIRED;
                }
                return RefreshResult.NOT_YET_ELIGIBLE;
            }
        } else {
            throw new IllegalArgumentException("Unsupported social platform.");
        }

        OAuthTokenResponse response;
        try {
            if (platform == SocialPlatform.INSTAGRAM) {
                String accessToken = encryptionService.decrypt(
                        credential.getAccessTokenCiphertext());
                response = tokenClient.refreshInstagramLongLivedToken(accessToken);
            } else {
                // Google refresh requests use the refresh token only; the access token is neither
                // needed nor decrypted, so a damaged/expired access ciphertext does not block refresh.
                String refreshToken = encryptionService.decrypt(
                        credential.getRefreshTokenCiphertext());
                response = tokenClient.refreshYouTubeAccessToken(refreshToken);
            }
        } catch (SocialTokenProviderException exception) {
            return handleProviderFailure(exception, credential, profile, expired);
        }

        if (!isComplete(response)) {
            if (expired) markExpiredCredential(credential, profile, platform);
            return RefreshResult.INVALID_RESPONSE;
        }

        OffsetDateTime expiresAt = OffsetDateTime.now().plusSeconds(response.expiresIn());
        String[] scopes = response.scope() == null || response.scope().isBlank()
                ? credential.getGrantedScopes()
                : response.scope().trim().split("\\s+");
        credentialService.saveTokens(profile, response.accessToken(), response.refreshToken(),
                expiresAt, scopes);
        profile.setConnectionStatus(SocialConnectionStatus.CONNECTED);
        return RefreshResult.REFRESHED;
    }

    private RefreshResult handleProviderFailure(
            SocialTokenProviderException exception,
            CreatorPlatformCredential credential,
            CreatorPlatformProfile profile,
            boolean expired) {
        if (exception.getKind() == SocialTokenProviderException.Kind.INVALID_CREDENTIALS) {
            markReauthorizationRequired(credential, profile,
                    CreatorPlatformCredential.CredentialStatus.INVALID);
            return RefreshResult.REAUTHORIZATION_REQUIRED;
        }
        if (expired) {
            markExpiredCredential(credential, profile, profile.getPlatform());
        }
        return switch (exception.getKind()) {
            case TRANSIENT -> RefreshResult.RETRY_LATER;
            case CONFIGURATION -> RefreshResult.CONFIGURATION_ERROR;
            case INVALID_RESPONSE -> RefreshResult.INVALID_RESPONSE;
            case INVALID_CREDENTIALS -> RefreshResult.REAUTHORIZATION_REQUIRED;
        };
    }

    private void markExpiredCredential(
            CreatorPlatformCredential credential,
            CreatorPlatformProfile profile,
            SocialPlatform platform) {
        CreatorPlatformCredential.CredentialStatus status = platform == SocialPlatform.INSTAGRAM
                ? CreatorPlatformCredential.CredentialStatus.INVALID
                : CreatorPlatformCredential.CredentialStatus.REFRESH_REQUIRED;
        markReauthorizationRequired(credential, profile, status);
    }

    private void markReauthorizationRequired(
            CreatorPlatformCredential credential,
            CreatorPlatformProfile profile,
            CreatorPlatformCredential.CredentialStatus credentialStatus) {
        credential.setCredentialStatus(credentialStatus);
        profile.setConnectionStatus(SocialConnectionStatus.REAUTH_REQUIRED);
        credentialRepository.save(credential);
    }

    private static OffsetDateTime latestTimestamp(OffsetDateTime first, OffsetDateTime second) {
        if (first == null) return second;
        if (second == null) return first;
        return first.isAfter(second) ? first : second;
    }

    private static boolean hasRequiredInstagramScope(String[] scopes) {
        return scopes != null && Arrays.asList(scopes).contains(INSTAGRAM_REQUIRED_SCOPE);
    }

    private static boolean hasRefreshToken(CreatorPlatformCredential credential) {
        return credential.getRefreshTokenCiphertext() != null
                && !credential.getRefreshTokenCiphertext().isBlank();
    }

    private static boolean isComplete(OAuthTokenResponse response) {
        return response != null && response.accessToken() != null
                && !response.accessToken().isBlank() && response.expiresIn() != null
                && response.expiresIn() > 0;
    }
}
