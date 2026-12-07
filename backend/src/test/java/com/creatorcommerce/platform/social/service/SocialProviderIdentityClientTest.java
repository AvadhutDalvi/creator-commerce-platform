package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SocialProviderIdentityClientTest {

    private SocialProviderIdentityClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SocialProviderIdentityClient(builder);
    }

    @Test
    void shouldRejectNullPlatform() {
        assertThrows(
                IllegalArgumentException.class,
                () -> client.fetchIdentity(null, "access-token")
        );
    }

    @Test
    void shouldRejectBlankAccessToken() {
        assertThrows(
                IllegalArgumentException.class,
                () -> client.fetchIdentity(SocialPlatform.YOUTUBE, " ")
        );
    }

    @Test
    void rejectsInstagramIdentityLookupWithoutHttpRequest() {
        assertThrows(ResourceConflictException.class, () ->
                client.fetchIdentity(SocialPlatform.INSTAGRAM, "access-token-placeholder"));
        server.verify();
    }

    @Disabled("Instagram identity retrieval is disabled; rejection is covered separately.")
    @Test
    void shouldFetchInstagramIdentity() {
        server.expect(requestTo(
                        "https://graph.instagram.com/me?fields=user_id,username,followers_count"))
                .andExpect(method(GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer instagram-token"))
                .andRespond(withSuccess(
                        """
                        {
                          "user_id": "123456789",
                          "username": "test_creator",
                          "followers_count": 12500
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        SocialProviderIdentity identity = client.fetchIdentity(
                SocialPlatform.INSTAGRAM,
                "instagram-token"
        );

        assertEquals("123456789", identity.providerAccountId());
        assertEquals("test_creator", identity.username());
        assertEquals(
                "https://www.instagram.com/test_creator/",
                identity.profileUrl()
        );
        assertEquals(12500L, identity.followerCount());
        assertFalse(identity.providerVerified());

        server.verify();
    }

    @Disabled("Instagram identity retrieval is disabled; rejection is covered separately.")
    @Test
    void shouldRejectInstagramResponseWithoutAccountId() {
        server.expect(requestTo(
                        "https://graph.instagram.com/me?fields=user_id,username,followers_count"))
                .andRespond(withSuccess(
                        """
                        {
                          "username": "test_creator"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        assertThrows(
                IllegalStateException.class,
                () -> client.fetchIdentity(
                        SocialPlatform.INSTAGRAM,
                        "instagram-token"
                )
        );

        server.verify();
    }

    @Test
void shouldFetchYouTubeChannelIdentity() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andExpect(method(GET))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer youtube-token"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": [
                        {
                          "id": "UC123456789",
                          "snippet": {
                            "title": "Test Creator",
                            "customUrl": "@testcreator"
                          },
                          "statistics": {
                            "subscriberCount": "25000"
                          }
                        }
                      ]
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    SocialProviderIdentity identity = client.fetchIdentity(
            SocialPlatform.YOUTUBE,
            "youtube-token"
    );

    assertEquals("UC123456789", identity.providerAccountId());
    assertEquals("@testcreator", identity.username());
    assertEquals(
            "https://www.youtube.com/channel/UC123456789",
            identity.profileUrl()
    );
    assertEquals(25000L, identity.followerCount());
    assertFalse(identity.providerVerified());

    server.verify();
}

@Test
void shouldHandleHiddenYouTubeSubscriberCount() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": [
                        {
                          "id": "UC123456789",
                          "snippet": {
                            "title": "Test Creator"
                          },
                          "statistics": {}
                        }
                      ]
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    SocialProviderIdentity identity = client.fetchIdentity(
            SocialPlatform.YOUTUBE,
            "youtube-token"
    );

    assertNull(identity.followerCount());

    server.verify();
}

@Test
void shouldRejectEmptyYouTubeChannelList() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": []
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    assertThrows(
            SocialOAuthActionRequiredException.class,
            () -> client.fetchIdentity(
                    SocialPlatform.YOUTUBE,
                    "youtube-token"
            )
    );

    server.verify();
}

@Test
void shouldRejectYouTubeResponseWithoutChannelId() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": [
                        {
                          "snippet": {
                            "title": "Test Creator"
                          }
                        }
                      ]
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    assertThrows(
            IllegalStateException.class,
            () -> client.fetchIdentity(
                    SocialPlatform.YOUTUBE,
                    "youtube-token"
            )
    );

    server.verify();
}

@Test
void shouldRejectMultipleYouTubeChannelsWithoutSelectingOne() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": [
                        {"id": "UC111", "snippet": {"title": "Channel One"}},
                        {"id": "UC222", "snippet": {"title": "Channel Two"}}
                      ]
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    SocialOAuthActionRequiredException exception = assertThrows(
            SocialOAuthActionRequiredException.class,
            () -> client.fetchIdentity(SocialPlatform.YOUTUBE, "youtube-token")
    );

    assertTrue(exception.getMessage().contains("multiple YouTube channels"));
    assertFalse(exception.getMessage().contains("UC111"));
    assertFalse(exception.getMessage().contains("UC222"));
    server.verify();
}

@Test
void shouldRejectYouTubeChannelPageWhenMoreResultsAreAvailable() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withSuccess(
                    """
                    {
                      "nextPageToken": "additional-page",
                      "items": [
                        {"id": "UC111", "snippet": {"title": "Channel One"}}
                      ]
                    }
                    """,
                    MediaType.APPLICATION_JSON
            ));

    assertThrows(
            SocialOAuthActionRequiredException.class,
            () -> client.fetchIdentity(SocialPlatform.YOUTUBE, "youtube-token")
    );
    server.verify();
}

@Test
void shouldSanitizeYouTubeProviderErrorBody() {
    String sensitiveProviderBody =
            "{\"error\":{\"message\":\"access-token-marker refresh-token-marker\"}}";
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withStatus(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(sensitiveProviderBody));

    SocialProviderIdentityException exception = assertThrows(
            SocialProviderIdentityException.class,
            () -> client.fetchIdentity(SocialPlatform.YOUTUBE, "youtube-token")
    );

    assertEquals(
            SocialProviderIdentityException.Kind.INVALID_CREDENTIALS,
            exception.getKind()
    );
    assertFalse(exception.getMessage().contains("access-token-marker"));
    assertFalse(exception.getMessage().contains("refresh-token-marker"));
    assertNull(exception.getCause());
    server.verify();
}

@Test
void shouldClassifyYouTubeHttp408AsTransientWithoutLeakingBody() {
    String sensitiveProviderBody =
            "{\"error\":{\"message\":\"refresh-token-marker client-secret-marker\"}}";
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(withStatus(HttpStatus.REQUEST_TIMEOUT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(sensitiveProviderBody));

    SocialProviderIdentityException exception = assertThrows(
            SocialProviderIdentityException.class,
            () -> client.fetchIdentity(SocialPlatform.YOUTUBE, "youtube-token")
    );

    assertEquals(SocialProviderIdentityException.Kind.TRANSIENT, exception.getKind());
    assertFalse(exception.getMessage().contains("refresh-token-marker"));
    assertFalse(exception.getMessage().contains("client-secret-marker"));
    assertNull(exception.getCause());
    server.verify();
}

@Test
void shouldSanitizeYouTubeTimeoutFailure() {
    server.expect(requestTo(
                    "https://youtube.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true&maxResults=50"))
            .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                    .withException(new SocketTimeoutException(
                            "access-token-marker refresh-token-marker client-secret-marker")));

    SocialProviderIdentityException exception = assertThrows(
            SocialProviderIdentityException.class,
            () -> client.fetchIdentity(SocialPlatform.YOUTUBE, "youtube-token")
    );

    assertEquals(SocialProviderIdentityException.Kind.TRANSIENT, exception.getKind());
    assertFalse(exception.getMessage().contains("access-token-marker"));
    assertFalse(exception.getMessage().contains("refresh-token-marker"));
    assertFalse(exception.getMessage().contains("client-secret-marker"));
    assertNull(exception.getCause());
    server.verify();
}
}
