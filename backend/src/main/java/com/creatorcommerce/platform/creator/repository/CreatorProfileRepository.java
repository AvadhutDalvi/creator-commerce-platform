
package com.creatorcommerce.platform.creator.repository;

import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CreatorProfileRepository
        extends JpaRepository<CreatorProfile, UUID> {

    Optional<CreatorProfile> findByUserId(UUID userId);

    Optional<CreatorProfile> findByUsernameIgnoreCase(String username);

    boolean existsByUserId(UUID userId);

    boolean existsByUsernameIgnoreCase(String username);
}
