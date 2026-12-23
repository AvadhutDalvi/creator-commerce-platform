package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDocumentUploadOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

import java.util.Optional;
import java.util.UUID;

public interface VerificationDocumentUploadOperationRepository
        extends JpaRepository<VerificationDocumentUploadOperation, UUID> {

    Optional<VerificationDocumentUploadOperation> findByIdAndVerificationApplicationId(UUID id, UUID applicationId);

    boolean existsByVerificationApplicationIdAndCompletedAtIsNull(UUID applicationId);

    boolean existsByVerificationApplicationIdAndDocumentTypeAndCompletedAtIsNull(UUID applicationId, String type);

    @Query("select o.verificationApplication.id from VerificationDocumentUploadOperation o where o.id = :id")
    Optional<UUID> applicationId(@Param("id") UUID id);

    @Query(value = """
            select id from verification_document_upload_operations
            where completed_at is null and (locked_until is null or locked_until <= now())
              and (next_attempt_at is null or next_attempt_at <= now())
            order by coalesce(next_attempt_at, created_at), id limit 25
            """, nativeQuery = true)
    List<UUID> dueIds();

    Optional<VerificationDocumentUploadOperation> findByVerificationApplicationIdAndIdempotencyKey(
            UUID applicationId, UUID idempotencyKey);
}
