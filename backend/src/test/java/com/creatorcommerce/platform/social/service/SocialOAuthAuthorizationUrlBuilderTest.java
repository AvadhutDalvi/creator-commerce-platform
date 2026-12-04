package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.config.SocialOAuthProviderProperties;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialOAuthAuthorizationUrlBuilderTest {

    private SocialOAuthProviderProperties properties;
    private SocialOAuthAuthorizationUrlBuilder builder;

    @BeforeEach
    void setUp() {
        properties = mock(SocialOAuthProviderProperties.class);
        builder = new SocialOAuthAuthorizationUrlBuilder(properties);
    }

    @Test
    void buildsInstagramAuthorizationUrl() {
        String clientId = "instagram-client-id";
        String redirectUri =
                "http://localhost:8080/api/social/oauth/instagram/callback?source=test";
        String state = "test-state";

        when(properties.getClientId(SocialPlatform.INSTAGRAM))
                .thenReturn(clientId);
        when(properties.getRedirectUri(SocialPlatform.INSTAGRAM))
                .thenReturn(redirectUri);

        String url = builder.buildAuthorizationUrl(
                SocialPlatform.INSTAGRAM,
                state,
                "unused-challenge",
                "S256"
        );

        assertTrue(url.startsWith(
                "https://www.instagram.com/oauth/authorize?"
        ));
        assertTrue(url.contains("client_id=" + clientId));
        assertTrue(url.contains("response_type=code"));
        assertTrue(url.contains("scope=instagram_business_basic"));
        assertTrue(url.contains("state=" + state));
        assertTrue(url.contains("redirect_uri="));

        String decodedUrl = URLDecoder.decode(
                url, StandardCharsets.UTF_8
        );
        assertTrue(decodedUrl.contains(redirectUri));

        verify(properties).requireConfigured(SocialPlatform.INSTAGRAM);
    }

    @Test
    void buildsYouTubeAuthorizationUrlWithPkce() {
        String clientId = "youtube-client-id";
        String redirectUri =
                "http://localhost:8080/api/social/oauth/youtube/callback";
        String state = "youtube-state";
        String challenge = "sample-code-challenge";

        when(properties.getClientId(SocialPlatform.YOUTUBE))
                .thenReturn(clientId);
        when(properties.getRedirectUri(SocialPlatform.YOUTUBE))
                .thenReturn(redirectUri);

        String url = builder.buildAuthorizationUrl(
                SocialPlatform.YOUTUBE,
                state,
                challenge,
                "S256"
        );

        assertTrue(url.startsWith(
                "https://accounts.google.com/o/oauth2/v2/auth?"
        ));
        assertTrue(url.contains("client_id=" + clientId));
        assertTrue(url.contains("response_type=code"));
        assertTrue(url.contains("access_type=offline"));
        assertTrue(url.contains("code_challenge=" + challenge));
        assertTrue(url.contains("code_challenge_method=S256"));
        assertTrue(url.contains("state=" + state));

        String decodedUrl = URLDecoder.decode(
                url, StandardCharsets.UTF_8
        );
        assertTrue(decodedUrl.contains(
                "https://www.googleapis.com/auth/youtube.readonly"
        ));
        assertTrue(decodedUrl.contains(redirectUri));

        verify(properties).requireConfigured(SocialPlatform.YOUTUBE);
    }
}