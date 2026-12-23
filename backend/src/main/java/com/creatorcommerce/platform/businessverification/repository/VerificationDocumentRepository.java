package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDocument;
import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, UUID> {

    List<VerificationDocument> findAllByVerificationApplicationIdAndDocumentStatusAndAssetDeletedAtIsNull(
            UUID applicationId, VerificationDocumentStatus status);

    List<VerificationDocument> findAllByVerificationApplicationIdOrderByUploadedAtDescIdDesc(UUID applicationId);

    Optional<VerificationDocument> findByIdAndVerificationApplicationIdAndDocumentStatusAndAssetDeletedAtIsNull(
            UUID id, UUID applicationId, VerificationDocumentStatus status);

    boolean existsByVerificationApplicationIdAndDocumentTypeAndDocumentStatus(
            UUID applicationId, String type, VerificationDocumentStatus status);

    boolean existsByObjectKeyOrProviderAssetId(String objectKey, String assetId);

    @Query("""
            select d from VerificationDocument d
            where d.verificationApplication.id = :applicationId and d.documentType = :type
              and d.documentStatus = ACTIVE
            """)
    Optional<VerificationDocument> findActive(@Param("applicationId") UUID applicationId, @Param("type") String type);

    @Query("""
            select count(d) from VerificationDocument d
            where d.verificationApplication.id = :applicationId and d.documentStatus <> REPLACED
            """)
    long countByVerificationApplicationId(@Param("applicationId") UUID verificationApplicationId);

    @Query("""
            select d.verificationApplication.id, count(d)
            from VerificationDocument d
            where d.verificationApplication.id in :applicationIds and d.documentStatus <> REPLACED
            group by d.verificationApplication.id
            """)
    List<Object[]> countByVerificationApplicationIds(@Param("applicationIds") Collection<UUID> applicationIds);
}
