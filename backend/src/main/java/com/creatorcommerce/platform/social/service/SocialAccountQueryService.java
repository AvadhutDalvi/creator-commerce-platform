package com.creatorcommerce.platform.social.service;

import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import com.creatorcommerce.platform.creator.repository.CreatorProfileRepository;
import com.creatorcommerce.platform.social.dto.SocialAccountResponse;
import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import com.creatorcommerce.platform.social.repository.CreatorPlatformProfileRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class SocialAccountQueryService {

    private final CreatorProfileRepository creatorProfileRepository;
    private final CreatorPlatformProfileRepository platformProfileRepository;

    public SocialAccountQueryService(
            CreatorProfileRepository creatorProfileRepository,
            CreatorPlatformProfileRepository platformProfileRepository) {
        this.creatorProfileRepository = creatorProfileRepository;
        this.platformProfileRepository = platformProfileRepository;
    }

    @Transactional(readOnly = true)
    public List<SocialAccountResponse> getMyAccounts() {
        UUID userId = authenticatedUserId();
        CreatorProfile creatorProfile = creatorProfileRepository.findByUserId(userId)
                .orElse(null);
        if (creatorProfile == null) {
            return List.of();
        }

        return platformProfileRepository.findAllByCreatorProfileIdAndPlatform(
                        creatorProfile.getId(), SocialPlatform.YOUTUBE)
                .stream()
                .map(SocialAccountQueryService::toResponse)
                .toList();
    }

    private static SocialAccountResponse toResponse(CreatorPlatformProfile profile) {
        return new SocialAccountResponse(
                profile.getId(),
                profile.getPlatform(),
                profile.getPlatformUsername(),
                profile.getProfileUrl(),
                profile.getFollowerCount(),
                profile.isVerified(),
                profile.getConnectionStatus());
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
