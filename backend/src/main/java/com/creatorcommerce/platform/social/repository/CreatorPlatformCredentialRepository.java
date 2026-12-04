package com.creatorcommerce.platform.social.repository;

import com.creatorcommerce.platform.social.entity.CreatorPlatformCredential;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.QueryHint;
import jakarta.persistence.LockModeType;

import java.util.UUID;

public interface CreatorPlatformCredentialRepository
        extends JpaRepository<CreatorPlatformCredential, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select c from CreatorPlatformCredential c where c.id = :id")
    java.util.Optional<CreatorPlatformCredential> findByIdForUpdate(@Param("id") UUID id);
}
