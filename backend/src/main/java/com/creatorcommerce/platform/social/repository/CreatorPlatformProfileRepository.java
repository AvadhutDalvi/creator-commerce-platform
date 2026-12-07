package com.creatorcommerce.platform.social.repository;

import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialPlatform;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CreatorPlatformProfileRepository
        extends JpaRepository<CreatorPlatformProfile, UUID> {

    List<CreatorPlatformProfile> findAllByCreatorProfileId(UUID creatorProfileId);

    List<CreatorPlatformProfile> findAllByCreatorProfileIdAndPlatform(
            UUID creatorProfileId,
            SocialPlatform platform);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select p from CreatorPlatformProfile p where p.id = :id")
    Optional<CreatorPlatformProfile> findByIdForUpdate(@Param("id") UUID id);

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
