package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ChecklistVersionRepository extends JpaRepository<ChecklistVersion, UUID> {

    Optional<ChecklistVersion> findByStatus(ChecklistVersionStatus status);

    Optional<ChecklistVersion> findByVersionNumber(int versionNumber);
}
