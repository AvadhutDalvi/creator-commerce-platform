package com.creatorcommerce.platform.business.repository;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BusinessProfileRepository
        extends JpaRepository<BusinessProfile, UUID> {

    Optional<BusinessProfile> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select bp from BusinessProfile bp where bp.user.id = :userId")
    Optional<BusinessProfile> findByUserIdForUpdate(@Param("userId") UUID userId);

    boolean existsByUserId(UUID userId);
}