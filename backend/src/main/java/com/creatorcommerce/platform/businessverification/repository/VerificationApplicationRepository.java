package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VerificationApplicationRepository extends JpaRepository<VerificationApplication, UUID> {

    boolean existsByUserIdAndStatus(UUID userId, VerificationApplicationStatus status);

    @EntityGraph(attributePaths = "checklistVersion")
    Optional<VerificationApplication> findByBusinessProfileIdAndAccountTypeAndStatusIn(
            UUID businessProfileId,
            VerificationAccountType accountType,
            Collection<VerificationApplicationStatus> statuses
    );

    @EntityGraph(attributePaths = "checklistVersion")
    Optional<VerificationApplication> findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
            UUID businessProfileId,
            VerificationAccountType accountType
    );

    @EntityGraph(attributePaths = "checklistVersion")
    List<VerificationApplication> findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
            UUID businessProfileId,
            VerificationAccountType accountType
    );

    @EntityGraph(attributePaths = "checklistVersion")
    Optional<VerificationApplication> findFirstByBusinessProfileIdAndAccountTypeAndStatusOrderByCreatedAtDescIdDesc(
            UUID businessProfileId,
            VerificationAccountType accountType,
            VerificationApplicationStatus status
    );

    boolean existsByBusinessProfileIdAndAccountTypeAndStatus(
            UUID businessProfileId,
            VerificationAccountType accountType,
            VerificationApplicationStatus status
    );

    Optional<VerificationApplication> findByIdAndBusinessProfileIdAndAccountType(
            UUID id,
            UUID businessProfileId,
            VerificationAccountType accountType
    );
}
