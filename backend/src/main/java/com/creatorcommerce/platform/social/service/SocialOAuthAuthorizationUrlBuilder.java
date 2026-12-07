package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.config.SocialOAuthProviderProperties;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class SocialOAuthAuthorizationUrlBuilder {

    private static final String INSTAGRAM_AUTHORIZATION_ENDPOINT =
            "https://www.instagram.com/oauth/authorize";

    private static final String GOOGLE_AUTHORIZATION_ENDPOINT =
            "https://accounts.google.com/o/oauth2/v2/auth";

    private static final String INSTAGRAM_SCOPE =
            "instagram_business_basic";

    private static final String YOUTUBE_SCOPE =
            "https://www.googleapis.com/auth/youtube.readonly";

    private final SocialOAuthProviderProperties properties;

    public SocialOAuthAuthorizationUrlBuilder(
            SocialOAuthProviderProperties properties
    ) {
        this.properties = properties;
    }

    public String buildAuthorizationUrl(
            SocialPlatform platform,
            String state,
            String codeChallenge,
            String codeChallengeMethod
    ) {
        return buildAuthorizationUrl(
                platform, state, codeChallenge, codeChallengeMethod, false);
    }

    public String buildAuthorizationUrl(
            SocialPlatform platform,
            String state,
            String codeChallenge,
            String codeChallengeMethod,
            boolean requestConsent
    ) {
        if (platform == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram integration is not available in this release.");
        }
        properties.requireConfigured(platform);

        String clientId = properties.getClientId(platform);
        String redirectUri = properties.getRedirectUri(platform);

        UriComponentsBuilder builder;

        switch (platform) {
            case INSTAGRAM -> builder = UriComponentsBuilder
                    .fromUriString(INSTAGRAM_AUTHORIZATION_ENDPOINT)
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", redirectUri)
                    .queryParam("response_type", "code")
                    .queryParam("scope", INSTAGRAM_SCOPE)
                    .queryParam("state", state);

            case YOUTUBE -> builder = UriComponentsBuilder
                    .fromUriString(GOOGLE_AUTHORIZATION_ENDPOINT)
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", redirectUri)
                    .queryParam("response_type", "code")
                    .queryParam("scope", YOUTUBE_SCOPE)
                    .queryParam("state", state)
                    .queryParam("access_type", "offline")
                    .queryParam("code_challenge", codeChallenge)
                    .queryParam(
                            "code_challenge_method",
                            codeChallengeMethod
                    );

            default -> throw new IllegalArgumentException(
                    "Unsupported social platform: " + platform
            );
        }

        if (platform == SocialPlatform.YOUTUBE && requestConsent) {
            builder.queryParam("prompt", "consent");
        }

        return builder.build().encode().toUriString();
    }
}
