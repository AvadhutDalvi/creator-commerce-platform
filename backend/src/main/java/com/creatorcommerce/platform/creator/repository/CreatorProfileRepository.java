
package com.creatorcommerce.platform.creator.repository;

import com.creatorcommerce.platform.creator.entity.CreatorProfile;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CreatorProfileRepository
        extends JpaRepository<CreatorProfile, UUID> {

    Optional<CreatorProfile> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select p from CreatorProfile p where p.id = :id")
    Optional<CreatorProfile> findByIdForUpdate(@Param("id") UUID id);

    Optional<CreatorProfile> findByUsernameIgnoreCase(String username);

    boolean existsByUserId(UUID userId);

    boolean existsByUsernameIgnoreCase(String username);
}
