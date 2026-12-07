package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformCredentialRepository;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import com.creatorcommerce.platform.social.repository.SocialOAuthTransactionRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class SocialAccountDisconnectService {

    private final CreatorPlatformProfileRepository profileRepository;
    private final CreatorPlatformCredentialRepository credentialRepository;
    private final SocialOAuthTransactionRepository transactionRepository;
    private final CreatorProfileRepository creatorProfileRepository;

    public SocialAccountDisconnectService(
            CreatorPlatformProfileRepository profileRepository,
            CreatorPlatformCredentialRepository credentialRepository,
            SocialOAuthTransactionRepository transactionRepository,
            CreatorProfileRepository creatorProfileRepository) {
        this.profileRepository = profileRepository;
        this.credentialRepository = credentialRepository;
        this.transactionRepository = transactionRepository;
        this.creatorProfileRepository = creatorProfileRepository;
    }

    @Transactional(timeout = 10)
    public void disconnect(UUID profileId) {
        if (profileId == null) {
            throw new ResourceNotFoundException("Social account was not found.");
        }
        UUID userId = authenticatedUserId();
        CreatorPlatformProfile candidate = profileRepository.findById(profileId)
                .filter(profile -> owns(profile, userId))
                .orElseThrow(() -> notFound());

        if (candidate.getPlatform() == SocialPlatform.INSTAGRAM) {
            throw new ResourceConflictException(
                    "Instagram disconnect is not available in this release.");
        }
        if (candidate.getPlatform() != SocialPlatform.YOUTUBE) {
            throw notFound();
        }

        // Every path that takes both locks uses credential first, profile second.
        CreatorPlatformCredential credential = credentialRepository
                .findByIdForUpdate(profileId).orElse(null);
        CreatorPlatformProfile profile = profileRepository.findByIdForUpdate(profileId)
                .filter(locked -> owns(locked, userId))
                .orElseThrow(() -> notFound());

        if (profile.getPlatform() != SocialPlatform.YOUTUBE) {
            throw notFound();
        }

        creatorProfileRepository.findByIdForUpdate(profile.getCreatorProfile().getId())
                .filter(locked -> locked.getUser() != null
                        && userId.equals(locked.getUser().getId()))
                .orElseThrow(() -> notFound());

        if (credential != null) {
            credentialRepository.delete(credential);
        }
        if (profile.getConnectionStatus() != SocialConnectionStatus.DISCONNECTED) {
            profile.setConnectionStatus(SocialConnectionStatus.DISCONNECTED);
            profileRepository.save(profile);
        }

        // Cancellation and local credential/profile changes commit atomically.
        transactionRepository.cancelOpenYouTubeTransactions(userId);
    }

    private static boolean owns(CreatorPlatformProfile profile, UUID userId) {
        return profile.getCreatorProfile() != null
                && profile.getCreatorProfile().getUser() != null
                && userId.equals(profile.getCreatorProfile().getUser().getId());
    }

    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("Social account was not found.");
    }

    private static UUID authenticatedUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getName() == null) {
            throw new IllegalStateException("User is not authenticated.");
        }
        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Authenticated principal is not a valid user ID.");
        }
    }
}
