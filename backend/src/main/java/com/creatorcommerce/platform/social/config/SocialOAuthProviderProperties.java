package com.creatorcommerce.platform.social.config;

import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SocialOAuthProviderProperties {

    private final String instagramClientId;
    private final String instagramClientSecret;
    private final String instagramRedirectUri;
    private final String youtubeClientId;
    private final String youtubeClientSecret;
    private final String youtubeRedirectUri;

    public SocialOAuthProviderProperties(
            @Value("${social.oauth.instagram.client-id:}") String instagramClientId,
            @Value("${social.oauth.instagram.client-secret:}") String instagramClientSecret,
            @Value("${social.oauth.instagram.redirect-uri:}") String instagramRedirectUri,
            @Value("${social.oauth.youtube.client-id:}") String youtubeClientId,
            @Value("${social.oauth.youtube.client-secret:}") String youtubeClientSecret,
            @Value("${social.oauth.youtube.redirect-uri:}") String youtubeRedirectUri
    ) {
        this.instagramClientId = instagramClientId;
        this.instagramClientSecret = instagramClientSecret;
        this.instagramRedirectUri = instagramRedirectUri;
        this.youtubeClientId = youtubeClientId;
        this.youtubeClientSecret = youtubeClientSecret;
        this.youtubeRedirectUri = youtubeRedirectUri;
    }

    public String getClientId(SocialPlatform platform) {
        return switch (platform) {
            case INSTAGRAM -> instagramClientId;
            case YOUTUBE -> youtubeClientId;
        };
    }

    public String getClientSecret(SocialPlatform platform) {
        return switch (platform) {
            case INSTAGRAM -> instagramClientSecret;
            case YOUTUBE -> youtubeClientSecret;
        };
    }

    public String getRedirectUri(SocialPlatform platform) {
        return switch (platform) {
            case INSTAGRAM -> instagramRedirectUri;
            case YOUTUBE -> youtubeRedirectUri;
        };
    }

    public void requireConfigured(SocialPlatform platform) {
        if (getClientId(platform).isBlank()
                || getRedirectUri(platform).isBlank()) {
            throw new IllegalStateException(
                    platform + " OAuth is not configured."
            );
        }
    }

    public void requireClientSecretConfigured(SocialPlatform platform) {
        if (getClientSecret(platform).isBlank()) {
            throw new IllegalStateException(
                    platform + " OAuth client secret is not configured."
            );
        }
    }
}