package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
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
                () -> client.fetchIdentity(SocialPlatform.INSTAGRAM, " ")
        );
    }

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
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true"))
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
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true"))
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
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true"))
            .andRespond(withSuccess(
                    """
                    {
                      "items": []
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
void shouldRejectYouTubeResponseWithoutChannelId() {
    server.expect(requestTo(
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true"))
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
}