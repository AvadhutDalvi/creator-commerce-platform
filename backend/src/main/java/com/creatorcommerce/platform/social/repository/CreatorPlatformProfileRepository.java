package com.creatorcommerce.platform.social.repository;

import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CreatorPlatformProfileRepository
        extends JpaRepository<CreatorPlatformProfile, UUID> {

    List<CreatorPlatformProfile> findAllByCreatorProfileId(UUID creatorProfileId);

    Optional<CreatorPlatformProfile> findByCreatorProfileIdAndPlatformAndPlatformUsernameIgnoreCase(
            UUID creatorProfileId,
            SocialPlatform platform,
            String platformUsername
    );

    Optional<CreatorPlatformProfile> findByPlatformAndProviderAccountId(
            SocialPlatform platform,
            String providerAccountId
    );

    boolean existsByPlatformAndProviderAccountId(
            SocialPlatform platform,
            String providerAccountId
    );
}
