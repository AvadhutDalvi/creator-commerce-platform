package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.config.SocialOAuthProviderProperties;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SocialOAuthTokenExchangeClientTest {

    private SocialOAuthProviderProperties properties;
    private SocialOAuthTokenExchangeClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        properties = mock(SocialOAuthProviderProperties.class);
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SocialOAuthTokenExchangeClient(builder, properties);
    }

    @Test
    void shouldRejectNullPlatform() {
        assertThrows(IllegalArgumentException.class,
                () -> client.exchangeAuthorizationCode(null, "authorization-code", null));
    }

    @Test
    void shouldRejectBlankAuthorizationCode() {
        assertThrows(IllegalArgumentException.class,
                () -> client.exchangeAuthorizationCode(SocialPlatform.YOUTUBE, " ", null));
    }

    @Test
    void rejectsInstagramTokenExchangeAndRefreshWithoutConfigurationOrHttp() {
        assertThrows(ResourceConflictException.class, () ->
                client.exchangeAuthorizationCode(
                        SocialPlatform.INSTAGRAM, "auth-code-placeholder", null));
        assertThrows(ResourceConflictException.class, () ->
                client.refreshInstagramLongLivedToken("access-token-placeholder"));
        org.mockito.Mockito.verifyNoInteractions(properties);
        server.verify();
    }

    @Disabled("Instagram provider exchange is disabled; rejection is covered separately.")
    @Test
    void shouldExchangeInstagramCodeThenShortLivedTokenForLongLivedToken() {
        configure(SocialPlatform.INSTAGRAM, "instagram-client", "instagram-secret",
                "https://example.test/instagram/callback");
        server.expect(requestTo("https://api.instagram.com/oauth/access_token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("client_id=instagram-client")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("client_secret=instagram-secret")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("grant_type=authorization_code")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("redirect_uri=https%3A%2F%2Fexample.test%2Finstagram%2Fcallback")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code=instagram-code")))
                .andRespond(withSuccess(
                        """
                        {"data":[{"access_token":"short-token","user_id":"123",
                        "permissions":"instagram_business_basic"}]}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://graph.instagram.com/access_token?grant_type=ig_exchange_token&client_secret=instagram-secret&access_token=short-token"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        """
                        {"access_token":"long-token","token_type":"bearer","expires_in":5183944}
                        """, MediaType.APPLICATION_JSON));

        var response = client.exchangeAuthorizationCode(
                SocialPlatform.INSTAGRAM, "instagram-code", null);

        assertEquals("long-token", response.accessToken());
        assertEquals(5183944L, response.expiresIn());
        assertEquals("instagram_business_basic", response.scope());
        assertEquals(123L, response.userId());
        assertTrue(response.toString().contains("<redacted>"));
        assertFalse(response.toString().contains("long-token"));
        server.verify();
    }

    @Disabled("Instagram provider exchange is disabled; rejection is covered separately.")
    @Test
    void shouldRejectInstagramShortLivedResponseWithoutToken() {
        configure(SocialPlatform.INSTAGRAM, "instagram-client", "instagram-secret",
                "https://example.test/instagram/callback");
        server.expect(requestTo("https://api.instagram.com/oauth/access_token"))
                .andRespond(withSuccess("{\"data\":[{\"user_id\":123}]}", MediaType.APPLICATION_JSON));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.exchangeAuthorizationCode(
                        SocialPlatform.INSTAGRAM, "instagram-code", null));

        assertEquals(SocialTokenProviderException.Kind.INVALID_RESPONSE, exception.getKind());
        server.verify();
    }

    @Disabled("Instagram provider exchange is disabled; rejection is covered separately.")
    @Test
    void shouldRejectInstagramCodeExchangeWhenPermissionsAreMissing() {
        configure(SocialPlatform.INSTAGRAM, "instagram-client", "instagram-secret",
                "https://example.test/instagram/callback");
        server.expect(requestTo("https://api.instagram.com/oauth/access_token"))
                .andRespond(withSuccess(
                        "{\"data\":[{\"access_token\":\"short-secret\",\"user_id\":\"123\"}]}",
                        MediaType.APPLICATION_JSON));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.exchangeAuthorizationCode(SocialPlatform.INSTAGRAM, "auth-secret", null));

        assertEquals(SocialTokenProviderException.Kind.INVALID_RESPONSE, exception.getKind());
        assertFalse(exception.getMessage().contains("short-secret"));
        assertFalse(exception.getMessage().contains("auth-secret"));
        server.verify();
    }

    @Disabled("Instagram provider exchange is disabled; rejection is covered separately.")
    @Test
    void shouldRejectMalformedInstagramPermissions() {
        configure(SocialPlatform.INSTAGRAM, "instagram-client", "instagram-secret",
                "https://example.test/instagram/callback");
        server.expect(requestTo("https://api.instagram.com/oauth/access_token"))
                .andRespond(withSuccess(
                        "{\"data\":[{\"access_token\":\"short-secret\",\"user_id\":\"123\",\"permissions\":[]}]} ",
                        MediaType.APPLICATION_JSON));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.exchangeAuthorizationCode(SocialPlatform.INSTAGRAM, "auth-secret", null));

        assertEquals(SocialTokenProviderException.Kind.INVALID_RESPONSE, exception.getKind());
        server.verify();
    }

    @Disabled("Instagram provider exchange is disabled; rejection is covered separately.")
    @Test
    void shouldRejectInstagramLongLivedResponseWithoutExpiry() {
        configure(SocialPlatform.INSTAGRAM, "instagram-client", "instagram-secret",
                "https://example.test/instagram/callback");
        server.expect(requestTo("https://api.instagram.com/oauth/access_token"))
                .andRespond(withSuccess(
                        "{\"access_token\":\"short-token\",\"permissions\":\"instagram_business_basic\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://graph.instagram.com/access_token?grant_type=ig_exchange_token&client_secret=instagram-secret&access_token=short-token"))
                .andRespond(withSuccess("{\"access_token\":\"long-token\"}", MediaType.APPLICATION_JSON));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.exchangeAuthorizationCode(
                        SocialPlatform.INSTAGRAM, "instagram-code", null));

        assertEquals(SocialTokenProviderException.Kind.INVALID_RESPONSE, exception.getKind());
        server.verify();
    }

    @Disabled("Instagram provider refresh is disabled; rejection is covered separately.")
    @Test
    void shouldRefreshInstagramLongLivedToken() {
        server.expect(requestTo("https://graph.instagram.com/refresh_access_token?grant_type=ig_refresh_token&access_token=old-long-token"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"access_token\":\"new-long-token\",\"expires_in\":5183944}",
                        MediaType.APPLICATION_JSON));

        var response = client.refreshInstagramLongLivedToken("old-long-token");

        assertEquals("new-long-token", response.accessToken());
        assertEquals(5183944L, response.expiresIn());
        server.verify();
    }

    @Disabled("Instagram provider refresh is disabled; rejection is covered separately.")
    @Test
    void shouldRejectInstagramRefreshResponseWithMissingAccessToken() {
        server.expect(requestTo("https://graph.instagram.com/refresh_access_token?grant_type=ig_refresh_token&access_token=old-long-token"))
                .andRespond(withSuccess("{\"expires_in\":5183944}", MediaType.APPLICATION_JSON));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshInstagramLongLivedToken("old-long-token"));

        assertEquals(SocialTokenProviderException.Kind.INVALID_RESPONSE, exception.getKind());
        server.verify();
    }

    @Test
    void shouldSendYouTubePkceVerifierOnInitialExchange() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret",
                "https://example.test/youtube/callback");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=test-verifier")))
                .andRespond(withSuccess(
                        "{\"access_token\":\"youtube-test-token\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));

        var response = client.exchangeAuthorizationCode(
                SocialPlatform.YOUTUBE, "youtube-code", "test-verifier");

        assertEquals("youtube-test-token", response.accessToken());
        assertEquals(3600L, response.expiresIn());
        server.verify();
    }

    @Test
    void shouldRefreshYouTubeAccessToken() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret", "unused");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("grant_type=refresh_token")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("refresh_token=existing-refresh")))
                .andRespond(withSuccess(
                        "{\"access_token\":\"new-access\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));

        var response = client.refreshYouTubeAccessToken("existing-refresh");

        assertEquals("new-access", response.accessToken());
        assertEquals(3600L, response.expiresIn());
        assertNull(response.refreshToken());
        assertNull(response.scope());
        server.verify();
    }

    @Test
    void shouldClassifyGoogleInvalidGrantWithoutExposingProviderBody() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret", "unused");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withBadRequest().body("{\"error\":\"invalid_grant\"}"));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshYouTubeAccessToken("existing-refresh"));

        assertEquals(SocialTokenProviderException.Kind.INVALID_CREDENTIALS, exception.getKind());
        assertFalse(exception.getMessage().contains("existing-refresh"));
        server.verify();
    }

    @Test
    void shouldClassifyGoogleInvalidClientAsConfigurationFailure() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret", "unused");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withBadRequest().body("{\"error\":\"invalid_client\"}"));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshYouTubeAccessToken("existing-refresh"));

        assertEquals(SocialTokenProviderException.Kind.CONFIGURATION, exception.getKind());
        assertFalse(exception.getMessage().contains("youtube-secret"));
        server.verify();
    }

    @Test
    void shouldClassifyProviderServerErrorsAsTransient() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret", "unused");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withServerError());

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshYouTubeAccessToken("existing-refresh"));

        assertEquals(SocialTokenProviderException.Kind.TRANSIENT, exception.getKind());
        server.verify();
    }

    @Test
    void shouldClassifyHttp408AsTransient() {
        configure(SocialPlatform.YOUTUBE, "youtube-client", "youtube-secret", "unused");
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withStatus(HttpStatus.REQUEST_TIMEOUT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"server_error\"}"));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshYouTubeAccessToken("existing-refresh"));

        assertEquals(SocialTokenProviderException.Kind.TRANSIENT, exception.getKind());
        assertFalse(exception.getMessage().contains("server_error"));
        server.verify();
    }

    @Disabled("Instagram provider refresh is disabled; rejection is covered separately.")
    @Test
    void shouldParseNestedInstagramInvalidCredentialErrorStructurally() {
        server.expect(requestTo("https://graph.instagram.com/refresh_access_token?grant_type=ig_refresh_token&access_token=old-long-token"))
                .andRespond(withBadRequest().body(
                        "{\"error\":{\"message\":\"expired token\",\"type\":\"OAuthException\",\"code\":190}}"));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshInstagramLongLivedToken("old-long-token"));

        assertEquals(SocialTokenProviderException.Kind.INVALID_CREDENTIALS, exception.getKind());
        assertFalse(exception.getMessage().contains("expired token"));
        server.verify();
    }

    @Disabled("Instagram provider refresh is disabled; rejection is covered separately.")
    @Test
    void shouldClassifyInstagramInvalidTokenAsReauthorizationRequired() {
        server.expect(requestTo("https://graph.instagram.com/refresh_access_token?grant_type=ig_refresh_token&access_token=old-long-token"))
                .andRespond(withBadRequest().body(
                        "{\"error_type\":\"OAuthException\",\"code\":190}"));

        var exception = assertThrows(SocialTokenProviderException.class,
                () -> client.refreshInstagramLongLivedToken("old-long-token"));

        assertEquals(SocialTokenProviderException.Kind.INVALID_CREDENTIALS, exception.getKind());
        assertFalse(exception.getMessage().contains("old-long-token"));
        server.verify();
    }

    private void configure(SocialPlatform platform, String clientId,
                           String secret, String redirectUri) {
        when(properties.getClientId(platform)).thenReturn(clientId);
        when(properties.getClientSecret(platform)).thenReturn(secret);
        when(properties.getRedirectUri(platform)).thenReturn(redirectUri);
    }
}
