package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.dto.OAuthTokenResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;
import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SocialTokenRefreshServiceTest {

    @Mock private CreatorPlatformCredentialRepository credentialRepository;
    @Mock private TokenEncryptionService encryptionService;
    @Mock private SocialOAuthTokenExchangeClient tokenClient;
    @Mock private SocialCredentialService credentialService;
    @Mock private CreatorPlatformCredential credential;
    @Mock private CreatorPlatformProfile profile;

    private SocialTokenRefreshService service;
    private UUID profileId;

    @BeforeEach
    void setUp() {
        service = new SocialTokenRefreshService(
                credentialRepository, encryptionService, tokenClient, credentialService);
        profileId = UUID.randomUUID();
        when(credentialRepository.findByIdForUpdate(profileId))
                .thenReturn(Optional.of(credential));
        when(credential.getCreatorPlatformProfile()).thenReturn(profile);
        when(profile.getId()).thenReturn(profileId);
        when(profile.getConnectionStatus()).thenReturn(SocialConnectionStatus.CONNECTED);
        when(profile.getPlatform()).thenReturn(SocialPlatform.YOUTUBE);
        lenient().when(credential.getAccessTokenCiphertext()).thenReturn("access-ciphertext");
        lenient().when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().plusHours(1));
        lenient().when(credential.getCreatedAt()).thenReturn(OffsetDateTime.now().minusDays(2));
        lenient().when(credential.getCredentialStatus()).thenReturn(
                CreatorPlatformCredential.CredentialStatus.ACTIVE);
        lenient().when(encryptionService.decrypt("access-ciphertext")).thenReturn("old-access-token");
        lenient().when(credential.getRefreshTokenCiphertext()).thenReturn("refresh-ciphertext");
        lenient().when(encryptionService.decrypt("refresh-ciphertext")).thenReturn("old-refresh-token");
    }

    @Test
    void shouldRefreshYouTubeAndPreserveMissingRefreshTokenAndScopes() {
        String[] scopes = {"https://www.googleapis.com/auth/youtube.readonly"};
        when(credential.getGrantedScopes()).thenReturn(scopes);
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenReturn(new OAuthTokenResponse("new-access-token", null,
                        3600L, null, "Bearer", null));

        var result = service.refreshCredential(profileId);

        assertEquals(SocialTokenRefreshService.RefreshResult.REFRESHED, result);
        verify(credentialRepository).findByIdForUpdate(profileId);
        verify(credentialService).saveTokens(
                eq(profile), eq("new-access-token"), isNull(), any(), same(scopes));
        verify(profile).setConnectionStatus(SocialConnectionStatus.CONNECTED);
        verify(credential, never()).setCredentialStatus(any());
        verify(encryptionService, never()).decrypt("access-ciphertext");
    }

    @Test
    void shouldUseInstagramLongLivedRefreshOperation() {
        when(profile.getPlatform()).thenReturn(SocialPlatform.INSTAGRAM);
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().plusDays(10));
        when(credential.getGrantedScopes()).thenReturn(new String[]{"instagram_business_basic"});
        when(tokenClient.refreshInstagramLongLivedToken("old-access-token"))
                .thenReturn(new OAuthTokenResponse("new-long-lived-token", null,
                        5183944L, null, "bearer", null));

        var result = service.refreshCredential(profileId);

        assertEquals(SocialTokenRefreshService.RefreshResult.REFRESHED, result);
        verify(tokenClient).refreshInstagramLongLivedToken("old-access-token");
        verify(credentialService).saveTokens(
                eq(profile), eq("new-long-lived-token"), isNull(), any(), any(String[].class));
    }

    @Test
    void shouldMarkReauthorizationRequiredForInvalidCredentials() {
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenThrow(new SocialTokenProviderException(
                        SocialTokenProviderException.Kind.INVALID_CREDENTIALS,
                        "Provider rejected the stored social credential."));

        var result = service.refreshCredential(profileId);

        assertEquals(SocialTokenRefreshService.RefreshResult.REAUTHORIZATION_REQUIRED, result);
        verify(credential).setCredentialStatus(
                CreatorPlatformCredential.CredentialStatus.INVALID);
        verify(profile).setConnectionStatus(SocialConnectionStatus.REAUTH_REQUIRED);
        verify(credentialRepository).save(credential);
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
    }

    @Test
    void shouldLeaveStoredCredentialsUntouchedForTransientFailure() {
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenThrow(new SocialTokenProviderException(
                        SocialTokenProviderException.Kind.TRANSIENT,
                        "Social provider is temporarily unavailable."));

        assertEquals(SocialTokenRefreshService.RefreshResult.RETRY_LATER,
                service.refreshCredential(profileId));

        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
        verify(profile, never()).setConnectionStatus(any());
        verify(credential, never()).setCredentialStatus(any());
    }

    @Test
    void shouldNotOverwriteCredentialsForIncompleteRefreshResponse() {
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenReturn(new OAuthTokenResponse("new-access-token", null,
                        null, null, "Bearer", null));

        assertEquals(SocialTokenRefreshService.RefreshResult.INVALID_RESPONSE,
                service.refreshCredential(profileId));
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
        verify(profile, never()).setConnectionStatus(any());
    }

    @Test
    void shouldRequireReauthorizationWhenYoutubeRefreshTokenIsMissing() {
        when(credential.getRefreshTokenCiphertext()).thenReturn(null);
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().minusSeconds(1));

        var result = service.refreshCredential(profileId);

        assertEquals(SocialTokenRefreshService.RefreshResult.REAUTHORIZATION_REQUIRED, result);
        verify(credential).setCredentialStatus(
                CreatorPlatformCredential.CredentialStatus.INVALID);
        verify(profile).setConnectionStatus(SocialConnectionStatus.REAUTH_REQUIRED);
    }

    @Test
    void shouldNotAttemptInstagramRefreshBeforeTwentyFourHours() {
        when(profile.getPlatform()).thenReturn(SocialPlatform.INSTAGRAM);
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().plusDays(10));
        when(credential.getGrantedScopes()).thenReturn(new String[]{"instagram_business_basic"});
        when(credential.getCreatedAt()).thenReturn(OffsetDateTime.now().minusHours(23));

        assertEquals(SocialTokenRefreshService.RefreshResult.NOT_YET_ELIGIBLE,
                service.refreshCredential(profileId));

        verify(tokenClient, never()).refreshInstagramLongLivedToken(anyString());
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
        verify(profile, never()).setConnectionStatus(any());
    }

    @Test
    void shouldMarkExpiredInstagramCredentialUnusableWithoutProviderCall() {
        when(profile.getPlatform()).thenReturn(SocialPlatform.INSTAGRAM);
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().minusSeconds(1));
        when(credential.getGrantedScopes()).thenReturn(new String[]{"instagram_business_basic"});

        assertEquals(SocialTokenRefreshService.RefreshResult.REAUTHORIZATION_REQUIRED,
                service.refreshCredential(profileId));

        verify(tokenClient, never()).refreshInstagramLongLivedToken(anyString());
        verify(credential).setCredentialStatus(CreatorPlatformCredential.CredentialStatus.INVALID);
        verify(profile).setConnectionStatus(SocialConnectionStatus.REAUTH_REQUIRED);
    }

    @Test
    void shouldMarkExpiredYoutubeCredentialUnusableAfterTransientFailure() {
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().minusSeconds(1));
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenThrow(new SocialTokenProviderException(
                        SocialTokenProviderException.Kind.TRANSIENT,
                        "Social provider is temporarily unavailable."));

        assertEquals(SocialTokenRefreshService.RefreshResult.RETRY_LATER,
                service.refreshCredential(profileId));

        verify(credential).setCredentialStatus(
                CreatorPlatformCredential.CredentialStatus.REFRESH_REQUIRED);
        verify(profile).setConnectionStatus(SocialConnectionStatus.REAUTH_REQUIRED);
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
    }

    @Test
    void shouldLeaveUnexpiredYoutubeCredentialUsableAfterTransientFailure() {
        when(tokenClient.refreshYouTubeAccessToken("old-refresh-token"))
                .thenThrow(new SocialTokenProviderException(
                        SocialTokenProviderException.Kind.TRANSIENT,
                        "Social provider is temporarily unavailable."));

        assertEquals(SocialTokenRefreshService.RefreshResult.RETRY_LATER,
                service.refreshCredential(profileId));

        verify(credential, never()).setCredentialStatus(any());
        verify(profile, never()).setConnectionStatus(any());
        verify(credentialService, never()).saveTokens(any(), any(), any(), any(), any());
    }

    @Test
    void shouldNotRefreshInstagramWhenRequiredScopeIsMissing() {
        when(profile.getPlatform()).thenReturn(SocialPlatform.INSTAGRAM);
        when(credential.getTokenExpiresAt()).thenReturn(OffsetDateTime.now().plusDays(2));
        when(credential.getGrantedScopes()).thenReturn(new String[]{"instagram_basic"});

        assertEquals(SocialTokenRefreshService.RefreshResult.REAUTHORIZATION_REQUIRED,
                service.refreshCredential(profileId));

        verify(tokenClient, never()).refreshInstagramLongLivedToken(anyString());
        verify(credential).setCredentialStatus(
                CreatorPlatformCredential.CredentialStatus.REFRESH_REQUIRED);
    }
}
