
package com.creatorcommerce.platform.social.controller;

import com.creatorcommerce.platform.common.response.ApiResponse;
import com.creatorcommerce.platform.social.dto.OAuthStartResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthStartRequest;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.service.SocialOAuthCallbackService;
import com.creatorcommerce.platform.social.service.SocialOAuthService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocialOAuthControllerTest {

    @Test
    void startOAuthShouldReturnSuccessfulResponse() {
        SocialOAuthService socialOAuthService = mock(SocialOAuthService.class);
        SocialOAuthCallbackService callbackService =
                mock(SocialOAuthCallbackService.class);

        SocialOAuthController controller =
                new SocialOAuthController(socialOAuthService, callbackService);

        UUID categoryId = UUID.randomUUID();

        OAuthStartResponse expectedResponse = new OAuthStartResponse(
                SocialPlatform.YOUTUBE,
                "https://example.test/oauth",
                "test-state",
                "test-code-challenge",
                "S256",
                OffsetDateTime.now().plusMinutes(10)
        );

        when(socialOAuthService.createAuthorizationRequest(
                SocialPlatform.YOUTUBE,
                categoryId
        )).thenReturn(expectedResponse);

        SocialOAuthStartRequest request =
                new SocialOAuthStartRequest(categoryId);

        ResponseEntity<ApiResponse<OAuthStartResponse>> response =
                controller.startOAuth(SocialPlatform.YOUTUBE, request);

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals(
                "Social OAuth request created successfully",
                response.getBody().message()
        );
        assertEquals(expectedResponse, response.getBody().data());

        verify(socialOAuthService).createAuthorizationRequest(
                SocialPlatform.YOUTUBE,
                categoryId
        );
    }

    @Test
    void callbackShouldReturnSafeResponseDto() throws Exception {
        SocialOAuthService socialOAuthService = mock(SocialOAuthService.class);
        SocialOAuthCallbackService callbackService =
                mock(SocialOAuthCallbackService.class);

        SocialOAuthController controller =
                new SocialOAuthController(socialOAuthService, callbackService);

        CreatorPlatformProfile profile = mock(CreatorPlatformProfile.class);

        when(profile.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);
        when(profile.getPlatformUsername()).thenReturn("test-channel");
        when(profile.getProfileUrl()).thenReturn(
                "https://youtube.com/@test-channel"
        );
        when(profile.getFollowerCount()).thenReturn(1500L);
        when(profile.isVerified()).thenReturn(false);
        when(profile.getConnectionStatus()).thenReturn(
                SocialConnectionStatus.CONNECTED
        );

        when(callbackService.handleCallback(
                SocialPlatform.YOUTUBE,
                "authorization-code",
                "valid-state",
                null
        )).thenReturn(profile);

        ResponseEntity<ApiResponse<SocialOAuthCallbackResponse>> response =
                controller.handleCallback(
                        SocialPlatform.YOUTUBE,
                        "authorization-code",
                        "valid-state",
                        null
                );

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().success());
        assertEquals(
                "Social account connected successfully",
                response.getBody().message()
        );

        SocialOAuthCallbackResponse data = response.getBody().data();

        assertNotNull(data);
        assertEquals(SocialPlatform.YOUTUBE, data.platform());
        assertEquals("test-channel", data.platformUsername());
        assertEquals(
                "https://youtube.com/@test-channel",
                data.profileUrl()
        );
        assertEquals(1500L, data.followerCount());
        assertFalse(data.verified());
        assertEquals(SocialConnectionStatus.CONNECTED, data.connectionStatus());

        String responseJson = JsonMapper.builder().build()
                .writeValueAsString(response.getBody());
        assertFalse(responseJson.contains("authorization-code"));
        assertFalse(responseJson.contains("access_token"));
        assertFalse(responseJson.contains("refresh_token"));
        assertFalse(responseJson.contains("client_secret"));
        assertFalse(responseJson.contains("code_verifier"));

        verify(callbackService).handleCallback(
                SocialPlatform.YOUTUBE,
                "authorization-code",
                "valid-state",
                null
        );
    }

    @Test
    void callbackReturnsSafeActionableConflictWithoutProviderDetails() {
        SocialOAuthService socialOAuthService = mock(SocialOAuthService.class);
        SocialOAuthCallbackService callbackService =
                mock(SocialOAuthCallbackService.class);
        SocialOAuthController controller =
                new SocialOAuthController(socialOAuthService, callbackService);
        String safeMessage =
                "This Google account has multiple YouTube channels. For now, connect with a Google account that has exactly one channel.";

        when(callbackService.handleCallback(
                eq(SocialPlatform.YOUTUBE),
                anyString(),
                anyString(),
                isNull()
        )).thenThrow(new com.creatorcommerce.platform.social.service
                .SocialOAuthActionRequiredException(safeMessage));

        ResponseEntity<ApiResponse<SocialOAuthCallbackResponse>> response =
                controller.handleCallback(
                        SocialPlatform.YOUTUBE,
                        "authorization-code-marker",
                        "state-marker",
                        null
                );

        assertEquals(409, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());
        assertEquals(safeMessage, response.getBody().message());
        assertNull(response.getBody().data());
        assertFalse(response.getBody().message().contains("authorization-code-marker"));
        assertFalse(response.getBody().message().contains("access-token-marker"));
    }
}
