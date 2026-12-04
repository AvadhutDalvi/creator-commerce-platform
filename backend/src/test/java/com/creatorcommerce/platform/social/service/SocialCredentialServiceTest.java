package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

class SocialCredentialServiceTest {

    @Test
    void shouldPreserveExistingRefreshCiphertextAndScopesWhenRefreshOmitsThem() {
        CreatorPlatformCredentialRepository repository =
                mock(CreatorPlatformCredentialRepository.class);
        TokenEncryptionService encryption = mock(TokenEncryptionService.class);
        CreatorPlatformCredential existing = mock(CreatorPlatformCredential.class);
        CreatorPlatformProfile profile = mock(CreatorPlatformProfile.class);
        UUID profileId = UUID.randomUUID();
        String[] existingScopes = {"https://www.googleapis.com/auth/youtube.readonly"};
        when(profile.getId()).thenReturn(profileId);
        when(encryption.encrypt("new-access-token")).thenReturn("new-access-ciphertext");
        when(repository.findById(profileId)).thenReturn(Optional.of(existing));
        when(existing.getRefreshTokenCiphertext()).thenReturn("existing-refresh-ciphertext");
        when(existing.getGrantedScopes()).thenReturn(existingScopes);
        when(repository.save(existing)).thenReturn(existing);

        SocialCredentialService service = new SocialCredentialService(repository, encryption);
        CreatorPlatformCredential saved = service.saveTokens(
                profile, "new-access-token", null, OffsetDateTime.now().plusHours(1), new String[0]);

        assertSame(existing, saved);
        verify(existing).updateTokens(
                eq("new-access-ciphertext"), eq("existing-refresh-ciphertext"),
                any(OffsetDateTime.class), same(existingScopes), eq(1));
        verify(encryption, never()).encrypt("existing-refresh-ciphertext");
    }
}
