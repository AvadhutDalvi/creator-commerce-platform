package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;

@Service
public class SocialCredentialService {

    private static final int CURRENT_KEY_VERSION = 1;

    private final CreatorPlatformCredentialRepository credentialRepository;
    private final TokenEncryptionService encryptionService;

    public SocialCredentialService(
            CreatorPlatformCredentialRepository credentialRepository,
            TokenEncryptionService encryptionService) {
        this.credentialRepository = credentialRepository;
        this.encryptionService = encryptionService;
    }

    @Transactional
    public CreatorPlatformCredential saveTokens(
            CreatorPlatformProfile profile,
            String accessToken,
            String refreshToken,
            OffsetDateTime tokenExpiresAt,
            String[] grantedScopes) {

        if (profile == null || profile.getId() == null) {
            throw new IllegalArgumentException(
                    "A persisted social profile is required.");
        }

        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalArgumentException(
                    "Access token must not be empty.");
        }

        String encryptedAccessToken =
                encryptionService.encrypt(accessToken);

        Optional<CreatorPlatformCredential> existing =
                credentialRepository.findById(profile.getId());

        String encryptedRefreshToken = null;

        if (refreshToken != null && !refreshToken.isBlank()) {
            encryptedRefreshToken =
                    encryptionService.encrypt(refreshToken);
        } else if (existing.isPresent()) {
            encryptedRefreshToken =
                    existing.get().getRefreshTokenCiphertext();
        }

        String[] effectiveScopes = grantedScopes;
        if ((effectiveScopes == null || effectiveScopes.length == 0)
                && existing.isPresent()) {
            effectiveScopes = existing.get().getGrantedScopes();
        }

        CreatorPlatformCredential credential;

        if (existing.isPresent()) {
            credential = existing.get();

            credential.updateTokens(
                    encryptedAccessToken,
                    encryptedRefreshToken,
                    tokenExpiresAt,
                    effectiveScopes,
                    CURRENT_KEY_VERSION);
        } else {
            credential = new CreatorPlatformCredential(
                    profile,
                    encryptedAccessToken,
                    encryptedRefreshToken,
                    tokenExpiresAt,
                    effectiveScopes,
                    CURRENT_KEY_VERSION);
        }

        return credentialRepository.save(credential);
    }
}
