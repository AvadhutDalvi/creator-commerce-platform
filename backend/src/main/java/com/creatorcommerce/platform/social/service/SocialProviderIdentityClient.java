package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

@Component
public class SocialProviderIdentityClient {

    private static final String INSTAGRAM_IDENTITY_URL =
            "https://graph.instagram.com/me";

    private static final String YOUTUBE_CHANNELS_URL =
            "https://www.googleapis.com/youtube/v3/channels";

    private final RestClient restClient;

    public SocialProviderIdentityClient() {
        this(RestClient.builder());
    }

    SocialProviderIdentityClient(RestClient.Builder builder) {
        this.restClient = builder.build();
    }

    public SocialProviderIdentity fetchIdentity(
            SocialPlatform platform,
            String accessToken
    ) {
        if (platform == null) {
            throw new IllegalArgumentException("Social platform is required");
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

        InstagramIdentityResponse response = restClient.get()
                .uri(INSTAGRAM_IDENTITY_URL + "?fields=user_id,username,followers_count")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(InstagramIdentityResponse.class);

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

        YouTubeChannelsResponse response = restClient.get()
                .uri(YOUTUBE_CHANNELS_URL + "?part=snippet,statistics&mine=true")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(YouTubeChannelsResponse.class);

        if (response == null
                || response.items() == null
                || response.items().isEmpty()) {
            throw new IllegalStateException(
                    "YouTube returned no authenticated channel"
            );
        }

        YouTubeChannel channel = response.items().get(0);

        if (channel.id() == null || channel.id().isBlank()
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

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record InstagramIdentityResponse(
            @JsonProperty("user_id") String userId,
            String username,
            @JsonProperty("followers_count") Long followersCount
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record YouTubeChannelsResponse(
            List<YouTubeChannel> items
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