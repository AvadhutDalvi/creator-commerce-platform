package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.entity.Campaign;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;

import java.util.Optional;
import java.util.UUID;

public interface CampaignRepository extends JpaRepository<Campaign, UUID> {
    @EntityGraph(attributePaths = "category")
    Optional<Campaign> findByIdAndBusinessProfileId(UUID id, UUID businessProfileId);

    @EntityGraph(attributePaths = "category")
    Page<Campaign> findByBusinessProfileIdOrderByCreatedAtDescIdDesc(UUID businessProfileId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Campaign c where c.id = :id and c.businessProfile.id = :owner")
    Optional<Campaign> lockOwned(UUID id, UUID owner);
}
