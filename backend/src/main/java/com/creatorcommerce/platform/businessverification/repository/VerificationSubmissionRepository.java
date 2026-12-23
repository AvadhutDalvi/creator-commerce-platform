package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationSubmission;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface VerificationSubmissionRepository extends JpaRepository<VerificationSubmission, UUID> {
    boolean existsByApplicationId(UUID applicationId);
    java.util.Optional<VerificationSubmission> findByIdAndApplicationId(UUID id, UUID applicationId);
}
