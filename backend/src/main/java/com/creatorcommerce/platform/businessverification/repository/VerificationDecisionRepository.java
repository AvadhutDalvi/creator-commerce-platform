package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VerificationDecisionRepository extends JpaRepository<VerificationDecision, UUID> {

    List<VerificationDecision> findAllByVerificationApplicationIdOrderByCreatedAtAsc(UUID verificationApplicationId);

    List<VerificationDecision> findAllByVerificationApplicationIdInOrderByCreatedAtAsc(
            Collection<UUID> verificationApplicationIds
    );
}
