package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

@Component
public class SocialProviderIdentityClient {

    private static final String INSTAGRAM_IDENTITY_URL =
            "https://graph.instagram.com/me";

    private static final String YOUTUBE_CHANNELS_URL =
            "https://youtube.googleapis.com/youtube/v3/channels";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(8);

    private final RestClient instagramRestClient;
    private final RestClient youtubeRestClient;

    public SocialProviderIdentityClient() {
        this(RestClient.builder(), timeoutConfiguredBuilder());
    }

    SocialProviderIdentityClient(RestClient.Builder builder) {
        this(builder, builder);
    }

    private SocialProviderIdentityClient(
            RestClient.Builder instagramBuilder,
            RestClient.Builder youtubeBuilder
    ) {
        this.instagramRestClient = instagramBuilder.build();
        this.youtubeRestClient = youtubeBuilder.build();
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

    public SocialProviderIdentity fetchIdentity(
            SocialPlatform platform,
            String accessToken
    ) {
        if (platform == null) {
            throw new IllegalArgumentException("Social platform is required");
        }
        if (platform == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram integration is not available in this release.");
        }

        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException("Access token is required");
        }

        return switch (platform) {
            case INSTAGRAM -> fetchInstagramIdentity(accessToken);
            case YOUTUBE -> fetchYouTubeIdentity(accessToken);
        };
    }

    private SocialProviderIdentity fetchInstagramIdentity(String accessToken) {

        InstagramIdentityResponse response;
        try {
            response = instagramRestClient.get()
                    .uri(INSTAGRAM_IDENTITY_URL + "?fields=user_id,username,followers_count")
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .retrieve()
                    .body(InstagramIdentityResponse.class);
        } catch (RestClientResponseException exception) {
            throw classifyProviderFailure(exception.getStatusCode().value(), false);
        } catch (ResourceAccessException exception) {
            throw transientFailure(false);
        } catch (RestClientException exception) {
            throw invalidResponse(false);
        }

        if (response == null
                || response.userId() == null
                || response.userId().isBlank()
                || response.username() == null
                || response.username().isBlank()) {
            throw new IllegalStateException(
                    "Instagram returned incomplete account identity"
            );
        }

        String username = response.username();

        return new SocialProviderIdentity(
                response.userId(),
                username,
                "https://www.instagram.com/" + username + "/",
                response.followersCount(),
                false
        );
    }

    private SocialProviderIdentity fetchYouTubeIdentity(String accessToken) {

        YouTubeChannelsResponse response;
        try {
            response = youtubeRestClient.get()
                    .uri(YOUTUBE_CHANNELS_URL
                            + "?part=snippet,statistics&mine=true&maxResults=50")
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .retrieve()
                    .body(YouTubeChannelsResponse.class);
        } catch (RestClientResponseException exception) {
            throw classifyProviderFailure(exception.getStatusCode().value(), true);
        } catch (ResourceAccessException exception) {
            throw transientFailure(true);
        } catch (RestClientException exception) {
            throw invalidResponse(true);
        }

        if (response == null
                || response.items() == null
                || response.items().isEmpty()) {
            throw new SocialOAuthActionRequiredException(
                    "No YouTube channel was found for this Google account. Choose a Google account with a YouTube channel and try again."
            );
        }

        if (response.items().size() > 1) {
            throw new SocialOAuthActionRequiredException(
                    "This Google account has multiple YouTube channels. For now, connect with a Google account that has exactly one channel."
            );
        }

        if (response.nextPageToken() != null
                && !response.nextPageToken().isBlank()) {
            throw new SocialOAuthActionRequiredException(
                    "This Google account has multiple YouTube channels. For now, connect with a Google account that has exactly one channel."
            );
        }

        YouTubeChannel channel = response.items().getFirst();

        if (channel == null
                || channel.id() == null || channel.id().isBlank()
                || channel.snippet() == null
                || channel.snippet().title() == null
                || channel.snippet().title().isBlank()) {
            throw new IllegalStateException(
                    "YouTube returned incomplete channel identity"
            );
        }

        String channelId = channel.id();
        String username = channel.snippet().customUrl();

        if (username == null || username.isBlank()) {
            username = channel.snippet().title();
        }

        Long subscriberCount = null;

        if (channel.statistics() != null
                && channel.statistics().subscriberCount() != null) {
            try {
                subscriberCount = Long.parseLong(
                        channel.statistics().subscriberCount()
                );
            } catch (NumberFormatException ignored) {
                // Keep subscriber count unavailable if the response is invalid.
            }
        }

        return new SocialProviderIdentity(
                channelId,
                username,
                "https://www.youtube.com/channel/" + channelId,
                subscriberCount,
                false
        );
    }

    private SocialProviderIdentityException classifyProviderFailure(
            int status,
            boolean youtube
    ) {
        if (status == 401 || status == 403) {
            return new SocialProviderIdentityException(
                    SocialProviderIdentityException.Kind.INVALID_CREDENTIALS,
                    youtube
                            ? "Google could not authorize the YouTube channel request. Reconnect your YouTube account."
                            : "Instagram could not authorize the account request. Reconnect your Instagram account."
            );
        }
        if (status == 408 || status == 425 || status == 429 || status >= 500) {
            return transientFailure(youtube);
        }
        return new SocialProviderIdentityException(
                SocialProviderIdentityException.Kind.CONFIGURATION,
                youtube
                        ? "Google rejected the YouTube channel request. Try again later or contact support."
                        : "Instagram rejected the account request. Try again later or contact support."
        );
    }

    private SocialProviderIdentityException transientFailure(boolean youtube) {
        return new SocialProviderIdentityException(
                SocialProviderIdentityException.Kind.TRANSIENT,
                youtube
                        ? "YouTube channel information is temporarily unavailable. Try again shortly."
                        : "Instagram account information is temporarily unavailable. Try again shortly."
        );
    }

    private SocialProviderIdentityException invalidResponse(boolean youtube) {
        return new SocialProviderIdentityException(
                SocialProviderIdentityException.Kind.INVALID_RESPONSE,
                youtube
                        ? "Google returned an invalid YouTube channel response. Try reconnecting your account."
                        : "Instagram returned an invalid account response. Try reconnecting your account."
        );
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record InstagramIdentityResponse(
            @JsonProperty("user_id") String userId,
            String username,
            @JsonProperty("followers_count") Long followersCount
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record YouTubeChannelsResponse(
            List<YouTubeChannel> items,
            String nextPageToken
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record YouTubeChannel(
            String id,
            YouTubeSnippet snippet,
            YouTubeStatistics statistics
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record YouTubeSnippet(
            String title,
            String customUrl
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record YouTubeStatistics(
            String subscriberCount
    ) {
    }
}
