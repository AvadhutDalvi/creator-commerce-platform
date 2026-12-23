package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VerificationDecisionRepository extends JpaRepository<VerificationDecision, UUID> {

    boolean existsBySubmissionId(UUID submissionId);

    @Query("select d from VerificationDecision d left join fetch d.submission "
            + "where d.verificationApplication.id = ?1 order by d.createdAt, d.id")
    List<VerificationDecision> findAllByVerificationApplicationIdOrderByCreatedAtAsc(UUID verificationApplicationId);

    @Query("select d from VerificationDecision d left join fetch d.submission "
            + "where d.verificationApplication.id in ?1 order by d.createdAt, d.id")
    List<VerificationDecision> findAllByVerificationApplicationIdInOrderByCreatedAtAsc(
            Collection<UUID> verificationApplicationIds
    );
}
