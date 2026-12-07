package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.config.SocialOAuthProviderProperties;
import com.creatorcommerce.platform.social.dto.InstagramCodeTokenResponse;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.net.http.HttpClient;
import java.time.Duration;

@Component
public class SocialOAuthTokenExchangeClient {

    private static final String INSTAGRAM_CODE_URL =
            "https://api.instagram.com/oauth/access_token";
    private static final String INSTAGRAM_LONG_LIVED_URL =
            "https://graph.instagram.com/access_token";
    private static final String INSTAGRAM_REFRESH_URL =
            "https://graph.instagram.com/refresh_access_token";
    private static final String YOUTUBE_TOKEN_URL =
            "https://oauth2.googleapis.com/token";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(8);
    private static final JsonMapper ERROR_JSON_MAPPER = JsonMapper.builder().build();

    private final RestClient restClient;
    private final SocialOAuthProviderProperties providerProperties;

    @Autowired
    public SocialOAuthTokenExchangeClient(
            SocialOAuthProviderProperties providerProperties) {
        this(timeoutConfiguredBuilder(), providerProperties);
    }

    private static RestClient.Builder timeoutConfiguredBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(RESPONSE_TIMEOUT);
        return RestClient.builder().requestFactory(requestFactory);
    }

    SocialOAuthTokenExchangeClient(
            RestClient.Builder restClientBuilder,
            SocialOAuthProviderProperties providerProperties) {
        this.restClient = restClientBuilder.build();
        this.providerProperties = providerProperties;
    }

    /** Keeps the existing callback contract; Instagram is fully exchanged before returning. */
    public OAuthTokenResponse exchangeAuthorizationCode(
            SocialPlatform platform,
            String authorizationCode,
            String codeVerifier) {
        if (platform == null) {
            throw new IllegalArgumentException("OAuth platform is required");
        }
        if (platform == SocialPlatform.INSTAGRAM) {
            throw instagramUnavailable();
        }
        if (authorizationCode == null || authorizationCode.isBlank()) {
            throw new IllegalArgumentException("Authorization code is required");
        }
        providerProperties.requireConfigured(platform);
        providerProperties.requireClientSecretConfigured(platform);

        return switch (platform) {
            case INSTAGRAM -> exchangeInstagramAuthorizationCode(authorizationCode);
            case YOUTUBE -> exchangeYouTubeAuthorizationCode(authorizationCode, codeVerifier);
        };
    }

    public OAuthTokenResponse refreshInstagramLongLivedToken(String accessToken) {
        throw instagramUnavailable();
    }

    private static ResourceConflictException instagramUnavailable() {
        return new ResourceConflictException(
                "Instagram integration is not available in this release.");
    }

    private OAuthTokenResponse refreshInstagramLongLivedTokenInternal(String accessToken) {
        requireToken(accessToken, "Instagram access token");
        OAuthTokenResponse response = getTokenResponse(INSTAGRAM_REFRESH_URL, List.of(
                new QueryParameter("grant_type", "ig_refresh_token"),
                new QueryParameter("access_token", accessToken)));
        requireInitialResponse(response, SocialPlatform.INSTAGRAM);
        return response;
    }

    public OAuthTokenResponse refreshYouTubeAccessToken(String refreshToken) {
        requireToken(refreshToken, "YouTube refresh token");
        try {
            providerProperties.requireConfigured(SocialPlatform.YOUTUBE);
            providerProperties.requireClientSecretConfigured(SocialPlatform.YOUTUBE);
        } catch (IllegalStateException exception) {
            throw new SocialTokenProviderException(
                    SocialTokenProviderException.Kind.CONFIGURATION,
                    "YouTube OAuth client configuration is incomplete.");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", providerProperties.getClientId(SocialPlatform.YOUTUBE));
        form.add("client_secret", providerProperties.getClientSecret(SocialPlatform.YOUTUBE));
        form.add("refresh_token", refreshToken);
        form.add("grant_type", "refresh_token");
        OAuthTokenResponse response = postForm(YOUTUBE_TOKEN_URL, form);
        requireInitialResponse(response, SocialPlatform.YOUTUBE);
        return response;
    }

    private OAuthTokenResponse exchangeInstagramAuthorizationCode(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", providerProperties.getClientId(SocialPlatform.INSTAGRAM));
        form.add("client_secret", providerProperties.getClientSecret(SocialPlatform.INSTAGRAM));
        form.add("code", code);
        form.add("grant_type", "authorization_code");
        form.add("redirect_uri", providerProperties.getRedirectUri(SocialPlatform.INSTAGRAM));

        InstagramCodeTokenResponse envelope;
        try {
            envelope = restClient.post().uri(INSTAGRAM_CODE_URL)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(InstagramCodeTokenResponse.class);
        } catch (RestClientResponseException exception) {
            throw classifyHttpFailure(exception, SocialPlatform.INSTAGRAM);
        } catch (ResourceAccessException exception) {
            throw transientFailure();
        } catch (RestClientException exception) {
            throw invalidResponse("Instagram returned an invalid authorization response.");
        }
        InstagramCodeTokenResponse.TokenData tokenData = envelope == null
                ? null
                : envelope.data() != null && !envelope.data().isEmpty()
                    ? envelope.data().get(0)
                    : new InstagramCodeTokenResponse.TokenData(
                            envelope.accessToken(), envelope.userId(), envelope.permissions());
        Long userId = parseLong(tokenData == null ? null : tokenData.userId());
        String permissions = normalizeInstagramPermissions(
                tokenData == null ? null : tokenData.permissions());
        if (permissions == null || !List.of(permissions.split("\\s+")).contains("instagram_business_basic")) {
            throw invalidResponse("Instagram authorization response did not include required permissions.");
        }
        OAuthTokenResponse shortLived = new OAuthTokenResponse(
                tokenData == null ? null : tokenData.accessToken(), null, null,
                permissions,
                null, userId);
        if (shortLived.accessToken() == null || shortLived.accessToken().isBlank()) {
            throw invalidResponse("Instagram authorization response was incomplete.");
        }

        OAuthTokenResponse longLived = getTokenResponse(INSTAGRAM_LONG_LIVED_URL, List.of(
                new QueryParameter("grant_type", "ig_exchange_token"),
                new QueryParameter("client_secret", providerProperties.getClientSecret(SocialPlatform.INSTAGRAM)),
                new QueryParameter("access_token", shortLived.accessToken())));
        requireInitialResponse(longLived, SocialPlatform.INSTAGRAM);
        return new OAuthTokenResponse(
                longLived.accessToken(), null, longLived.expiresIn(),
                shortLived.scope(), longLived.tokenType(), shortLived.userId());
    }

    private OAuthTokenResponse exchangeYouTubeAuthorizationCode(String code, String codeVerifier) {
        if (codeVerifier == null || codeVerifier.isBlank()) {
            throw new IllegalArgumentException("PKCE code verifier is required for YouTube");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", providerProperties.getClientId(SocialPlatform.YOUTUBE));
        form.add("client_secret", providerProperties.getClientSecret(SocialPlatform.YOUTUBE));
        form.add("code", code);
        form.add("grant_type", "authorization_code");
        form.add("redirect_uri", providerProperties.getRedirectUri(SocialPlatform.YOUTUBE));
        form.add("code_verifier", codeVerifier);
        OAuthTokenResponse response = postForm(YOUTUBE_TOKEN_URL, form);
        requireInitialResponse(response, SocialPlatform.YOUTUBE);
        return response;
    }

    private OAuthTokenResponse postForm(String url, MultiValueMap<String, String> form) {
        try {
            return restClient.post().uri(url)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(OAuthTokenResponse.class);
        } catch (RestClientResponseException exception) {
            throw classifyHttpFailure(exception, null);
        } catch (ResourceAccessException exception) {
            throw transientFailure();
        } catch (RestClientException exception) {
            throw invalidResponse("OAuth provider returned an invalid token response.");
        }
    }

    private OAuthTokenResponse getTokenResponse(String baseUrl, List<QueryParameter> parameters) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(baseUrl);
        parameters.forEach(parameter -> uri.queryParam(parameter.name(), parameter.value()));
        try {
            return restClient.get().uri(uri.build().encode().toUri())
                    .retrieve().body(OAuthTokenResponse.class);
        } catch (RestClientResponseException exception) {
            throw classifyHttpFailure(exception, null);
        } catch (ResourceAccessException exception) {
            throw transientFailure();
        } catch (RestClientException exception) {
            throw invalidResponse("OAuth provider returned an invalid token response.");
        }
    }

    private void requireInitialResponse(OAuthTokenResponse response, SocialPlatform platform) {
        if (response == null || response.accessToken() == null || response.accessToken().isBlank()
                || response.expiresIn() == null || response.expiresIn() <= 0) {
            throw invalidResponse(platform + " returned an incomplete token response.");
        }
    }

    private SocialTokenProviderException classifyHttpFailure(
            RestClientResponseException exception, SocialPlatform platform) {
        JsonNode body = parseErrorBody(exception);
        String error = text(body, "error");
        String type = text(body, "error_type");
        String nestedType = nestedText(body, "error", "type");
        String errorCode = text(body, "code");
        if (errorCode == null) errorCode = nestedText(body, "error", "code");
        if (errorCode == null) errorCode = text(body, "error_code");
        int status = exception.getStatusCode().value();
        if ("invalid_grant".equals(error)
                || ("190".equals(errorCode) && "OAuthException".equals(type))
                || ("190".equals(errorCode) && "OAuthException".equals(nestedType))) {
            return new SocialTokenProviderException(
                    SocialTokenProviderException.Kind.INVALID_CREDENTIALS,
                    "Provider rejected the stored social credential.");
        }
        if ("invalid_client".equals(error) || "unauthorized_client".equals(error)
                || "invalid_request".equals(error)
                || "invalid_scope".equals(error) || status == 401) {
            return new SocialTokenProviderException(
                    SocialTokenProviderException.Kind.CONFIGURATION,
                    "Social provider OAuth client configuration was rejected.");
        }
        if ("server_error".equals(error) || "temporarily_unavailable".equals(error)
                || status == 408 || status == 425 || status == 429
                || exception.getStatusCode().is5xxServerError()
                || isMetaTransientError(errorCode, error, type, nestedType)) {
            return new SocialTokenProviderException(
                    SocialTokenProviderException.Kind.TRANSIENT,
                    "Social provider is temporarily unavailable.");
        }
        if (error == null && errorCode == null && type == null && nestedType == null) {
            return invalidResponse("Social provider returned an unrecognized error response.");
        }
        return new SocialTokenProviderException(
                SocialTokenProviderException.Kind.INVALID_RESPONSE,
                "Social provider rejected the token request.");
    }

    private static JsonNode parseErrorBody(RestClientResponseException exception) {
        try {
            return ERROR_JSON_MAPPER.readTree(exception.getResponseBodyAsString());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) return null;
        JsonNode value = node.get(field);
        return value.isValueNode() ? value.asString() : null;
    }

    private static String nestedText(JsonNode node, String object, String field) {
        return node != null && node.path(object).isObject()
                ? text(node.get(object), field) : null;
    }

    private static boolean isMetaTransientError(
            String code, String message, String topType, String nestedType) {
        if (code == null || !("OAuthException".equals(topType)
                || "OAuthException".equals(nestedType))) return false;
        return List.of("1", "2", "4", "17", "341", "368").contains(code);
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Long.valueOf(value); } catch (NumberFormatException ignored) { return null; }
    }

    private static String normalizeInstagramPermissions(String permissions) {
        if (permissions == null || permissions.isBlank()) return null;
        return String.join(" ", permissions.replace(',', ' ').trim().split("\\s+"));
    }

    private static void requireToken(String token, String name) {
        if (token == null || token.isBlank()) throw new IllegalArgumentException(name + " is required");
    }

    private static SocialTokenProviderException invalidResponse(String message) {
        return new SocialTokenProviderException(
                SocialTokenProviderException.Kind.INVALID_RESPONSE, message);
    }

    private static SocialTokenProviderException transientFailure() {
        return new SocialTokenProviderException(
                SocialTokenProviderException.Kind.TRANSIENT,
                "Social provider could not be reached.");
    }

    private record QueryParameter(String name, String value) { }
}
