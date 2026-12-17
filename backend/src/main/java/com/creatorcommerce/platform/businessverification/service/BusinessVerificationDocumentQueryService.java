package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.dto.VerificationDocumentResponse;
import com.creatorcommerce.platform.businessverification.entity.VerificationDocument;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentUploadOperationRepository;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class BusinessVerificationDocumentQueryService {
    private final BusinessVerificationActorResolver actors;
    private final VerificationApplicationRepository applications;
    private final VerificationDocumentRepository documents;
    private final VerificationDocumentUploadOperationRepository operations;

    public BusinessVerificationDocumentQueryService(BusinessVerificationActorResolver actors,
            VerificationApplicationRepository applications, VerificationDocumentRepository documents,
            VerificationDocumentUploadOperationRepository operations) {
        this.actors = actors;
        this.applications = applications;
        this.documents = documents;
        this.operations = operations;
    }

    public List<VerificationDocumentResponse> list(UUID applicationId) {
        authorize(applicationId);
        return documents.findAllByVerificationApplicationIdOrderByUploadedAtDescIdDesc(applicationId)
                .stream().map(doc -> new VerificationDocumentResponse(doc.getId(), doc.getDocumentType(),
                        doc.getDocumentStatus(), doc.getDocumentStatus() == VerificationDocumentStatus.LEGACY
                                ? null : doc.getFileName(),
                        doc.getSizeBytes(), doc.getUploadedAt(), id(doc.getReplacesDocument()))).toList();
    }

    public DocumentUploadResult status(UUID applicationId, UUID operationId) {
        authorize(applicationId);
        var op = operations.findByIdAndVerificationApplicationId(operationId, applicationId)
                .orElseThrow(this::missing);
        return new DocumentUploadResult(op.getId(), op.getStatus(), id(op.getVerificationDocument()));
    }

    /** Internal only. End the database transaction before opening the private original. */
    public Original original(UUID applicationId, UUID documentId) {
        authorize(applicationId);
        var doc = documents.findByIdAndVerificationApplicationIdAndDocumentStatusAndAssetDeletedAtIsNull(
                documentId, applicationId, VerificationDocumentStatus.ACTIVE).orElseThrow(this::missing);
        return new Original(new StoredDocumentMetadata(doc.getStorageProvider(), doc.getProviderAssetId(),
                doc.getObjectKey(), doc.getResourceType(), doc.getDeliveryType(), "pdf", doc.getSizeBytes()),
                doc.getContentSha256());
    }

    public record Original(StoredDocumentMetadata metadata, String sha256) {
        @Override
        public String toString() {
            return "Original[redacted]";
        }
    }

    private void authorize(UUID applicationId) {
        var actor = actors.resolveBusinessOwnerForRead();
        applications.findByIdAndBusinessProfileIdAndAccountType(applicationId,
                actor.businessProfile().getId(), VerificationAccountType.BUSINESS)
                .filter(app -> actor.owner().getId().equals(app.getUser().getId()))
                .orElseThrow(this::missing);
    }

    private UUID id(VerificationDocument document) {
        return document == null ? null : document.getId();
    }

    private ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Verification resource not found");
    }
}
