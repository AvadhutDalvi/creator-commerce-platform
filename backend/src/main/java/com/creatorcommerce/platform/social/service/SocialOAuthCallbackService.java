
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.springframework.stereotype.Service;

@Service
public class SocialOAuthCallbackService {

    private final SocialOAuthService socialOAuthService;
    private final SocialOAuthTokenExchangeClient tokenExchangeClient;
    private final SocialProviderIdentityClient identityClient;
    private final SocialOAuthCallbackPersistenceService persistenceService;

    public SocialOAuthCallbackService(
            SocialOAuthService socialOAuthService,
            SocialOAuthTokenExchangeClient tokenExchangeClient,
            SocialProviderIdentityClient identityClient,
            SocialOAuthCallbackPersistenceService persistenceService
    ) {
        this.socialOAuthService = socialOAuthService;
        this.tokenExchangeClient = tokenExchangeClient;
        this.identityClient = identityClient;
        this.persistenceService = persistenceService;
    }

    public CreatorPlatformProfile handleCallback(
            SocialPlatform platform,
            String authorizationCode,
            String state,
            String providerError
    ) {
        if (platform == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram integration is not available in this release.");
        }
        SocialOAuthCallbackContext context =
                socialOAuthService.beginCallback(platform, state);

        String stateHash = context.stateHash();

        if (providerError != null && !providerError.isBlank()) {
            socialOAuthService.completeTransaction(
                    stateHash,
                    OAuthTransactionStatus.CANCELLED
            );

            throw new IllegalStateException(
                    "Social account authorization was cancelled."
            );
        }

        try {
            if (authorizationCode == null || authorizationCode.isBlank()) {
                throw new IllegalArgumentException(
                        "Authorization code is required."
                );
            }

            OAuthTokenResponse tokenResponse =
                    tokenExchangeClient.exchangeAuthorizationCode(
                            platform,
                            authorizationCode,
                            context.codeVerifier()
                    );

            SocialProviderIdentity identity =
                    identityClient.fetchIdentity(
                            platform,
                            tokenResponse.accessToken()
                    );

            CreatorPlatformProfile savedProfile =
                    persistenceService.persistConnection(
                            context,
                            identity,
                            tokenResponse
                    );

            return savedProfile;

        } catch (RuntimeException exception) {
            RuntimeException completionFailure = null;
            try {
                socialOAuthService.completeTransaction(
                        stateHash,
                        OAuthTransactionStatus.FAILED
                );
            } catch (RuntimeException completionException) {
                completionFailure = completionException;
            }

            if (exception instanceof SocialOAuthActionRequiredException actionRequired) {
                if (completionFailure != null) {
                    actionRequired.addSuppressed(completionFailure);
                }
                throw actionRequired;
            }

            if (completionFailure != null) {
                exception.addSuppressed(completionFailure);
            }

            throw new IllegalStateException(
                    "Unable to complete social account connection.",
                    exception
            );
        }
    }
}
