
package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.dto.SocialOAuthCallbackContext;
import com.creatorcommerce.platform.social.dto.SocialProviderIdentity;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.OAuthTransactionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SocialOAuthCallbackServiceTest {

    @Mock
    private SocialOAuthService socialOAuthService;

    @Mock
    private SocialOAuthTokenExchangeClient tokenExchangeClient;

    @Mock
    private SocialProviderIdentityClient identityClient;

    @Mock
    private SocialOAuthCallbackPersistenceService persistenceService;

    private SocialOAuthCallbackService callbackService;

    private SocialPlatform platform;
    private String authorizationCode;
    private String state;
    private String stateHash;

    private SocialOAuthCallbackContext context;
    private OAuthTokenResponse tokenResponse;
    private SocialProviderIdentity identity;
    private CreatorPlatformProfile savedProfile;

    @BeforeEach
    void setUp() {
        callbackService = new SocialOAuthCallbackService(
                socialOAuthService,
                tokenExchangeClient,
                identityClient,
                persistenceService
        );

        platform = SocialPlatform.YOUTUBE;
        authorizationCode = "test-authorization-code";
        state = "a".repeat(43);
        stateHash = "b".repeat(64);

        context = new SocialOAuthCallbackContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                platform,
                "test-code-verifier",
                stateHash
        );

        tokenResponse = new OAuthTokenResponse(
                "access-token",
                "refresh-token",
                3600L,
                "https://www.googleapis.com/auth/youtube.readonly",
                "Bearer",
                null
        );

        identity = new SocialProviderIdentity(
                "instagram-account-123",
                "test_creator",
                "https://www.instagram.com/test_creator/",
                12500L,
                false
        );

        savedProfile = mock(CreatorPlatformProfile.class);

        lenient().when(socialOAuthService.beginCallback(platform, state))
                .thenReturn(context);

        lenient().when(tokenExchangeClient.exchangeAuthorizationCode(
                platform,
                authorizationCode,
                context.codeVerifier()
        )).thenReturn(tokenResponse);

        lenient().when(identityClient.fetchIdentity(
                platform,
                tokenResponse.accessToken()
        )).thenReturn(identity);

        lenient().when(persistenceService.persistConnection(
                context,
                identity,
                tokenResponse
        )).thenReturn(savedProfile);
    }

    @Test
    void rejectsInstagramCallbackBeforeConsumingStateOrCallingProviders() {
        assertThrows(ResourceConflictException.class, () ->
                callbackService.handleCallback(
                        SocialPlatform.INSTAGRAM,
                        authorizationCode,
                        state,
                        null));

        verifyNoInteractions(socialOAuthService, tokenExchangeClient,
                identityClient, persistenceService);
    }

    @Test
    void shouldCompleteCallbackSuccessfully() {
        CreatorPlatformProfile result = callbackService.handleCallback(
                platform,
                authorizationCode,
                state,
                null
        );

        assertSame(savedProfile, result);

        verify(socialOAuthService).beginCallback(platform, state);

        verify(tokenExchangeClient).exchangeAuthorizationCode(
                platform,
                authorizationCode,
                context.codeVerifier()
        );

        verify(identityClient).fetchIdentity(
                platform,
                tokenResponse.accessToken()
        );

        verify(persistenceService).persistConnection(
                context,
                identity,
                tokenResponse
        );

        verify(socialOAuthService, never()).completeTransaction(
                stateHash,
                OAuthTransactionStatus.SUCCEEDED
        );
    }

    @Test
    void shouldCancelWhenProviderReturnsError() {
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        null,
                        state,
                        "access_denied"
                )
        );

        assertEquals(
                "Social account authorization was cancelled.",
                exception.getMessage()
        );

        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.CANCELLED
        );

        verifyNoInteractions(tokenExchangeClient);
        verifyNoInteractions(identityClient);
        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldFailWhenAuthorizationCodeIsMissing() {
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        " ",
                        state,
                        null
                )
        );

        assertEquals(
                "Unable to complete social account connection.",
                exception.getMessage()
        );

        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.FAILED
        );

        verifyNoInteractions(tokenExchangeClient);
        verifyNoInteractions(identityClient);
        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldMarkTransactionFailedWhenTokenExchangeFails() {
        when(tokenExchangeClient.exchangeAuthorizationCode(
                platform,
                authorizationCode,
                context.codeVerifier()
        )).thenThrow(new IllegalStateException("Provider token error"));

        assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        authorizationCode,
                        state,
                        null
                )
        );

        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.FAILED
        );

        verifyNoInteractions(identityClient);
        verifyNoInteractions(persistenceService);
    }

    @Test
    void shouldMarkTransactionFailedWhenIdentityLookupFails() {
        when(identityClient.fetchIdentity(
                platform,
                tokenResponse.accessToken()
        )).thenThrow(new IllegalStateException("Identity lookup error"));

        assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        authorizationCode,
                        state,
                        null
                )
        );

        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.FAILED
        );

        verify(persistenceService, never()).persistConnection(
                any(),
                any(),
                any()
        );
    }

    @Test
    void shouldReturnSafeActionRequiredOutcomeAndMarkTransactionFailed() {
        String safeMessage =
                "This Google account has multiple YouTube channels. For now, connect with a Google account that has exactly one channel.";
        when(identityClient.fetchIdentity(
                platform,
                tokenResponse.accessToken()
        )).thenThrow(new SocialOAuthActionRequiredException(safeMessage));

        SocialOAuthActionRequiredException exception = assertThrows(
                SocialOAuthActionRequiredException.class,
                () -> callbackService.handleCallback(
                        platform,
                        authorizationCode,
                        state,
                        null
                )
        );

        assertEquals(safeMessage, exception.getMessage());
        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.FAILED
        );
        verify(persistenceService, never()).persistConnection(any(), any(), any());
    }

    @Test
    void shouldMarkTransactionFailedWhenPersistenceFails() {
        when(persistenceService.persistConnection(
                context,
                identity,
                tokenResponse
        )).thenThrow(new IllegalStateException("Persistence error"));

        assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        authorizationCode,
                        state,
                        null
                )
        );

        verify(socialOAuthService).completeTransaction(
                stateHash,
                OAuthTransactionStatus.FAILED
        );
    }

    @Test
    void shouldPreserveOriginalFailureWhenTransactionCompletionFails() {
        RuntimeException originalFailure =
                new RuntimeException("Token exchange failed");

        RuntimeException completionFailure =
                new IllegalStateException("Transaction update failed");

        when(tokenExchangeClient.exchangeAuthorizationCode(
                platform,
                authorizationCode,
                context.codeVerifier()
        )).thenThrow(originalFailure);

        doThrow(completionFailure)
                .when(socialOAuthService)
                .completeTransaction(
                        stateHash,
                        OAuthTransactionStatus.FAILED
                );

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> callbackService.handleCallback(
                        platform,
                        authorizationCode,
                        state,
                        null
                )
        );

        assertEquals(
                "Unable to complete social account connection.",
                exception.getMessage()
        );

        assertSame(originalFailure, exception.getCause());

        assertEquals(1, exception.getCause().getSuppressed().length);
        assertSame(
                completionFailure,
                exception.getCause().getSuppressed()[0]
        );
    }
}
