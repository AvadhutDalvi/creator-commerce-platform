package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/** V2 legacy evidence and V14 managed business PDFs share the same application relationship. */
@Entity
@Table(name = "verification_documents")
public class VerificationDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_application_id", nullable = false)
    private VerificationApplication verificationApplication;

    @Column(name = "document_type", nullable = false, length = 60)
    private String documentType;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "object_key", nullable = false, columnDefinition = "TEXT")
    private String objectKey;

    @Column(name = "content_type", nullable = false, length = 150)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private OffsetDateTime uploadedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_status", length = 20, nullable = false)
    private VerificationDocumentStatus documentStatus;

    @Column(name = "storage_provider", length = 30)
    private String storageProvider;

    @Column(name = "provider_asset_id")
    private String providerAssetId;

    @Column(name = "resource_type", length = 20)
    private String resourceType;

    @Column(name = "delivery_type", length = 30)
    private String deliveryType;

    @Column(name = "content_sha256", length = 64)
    private String contentSha256;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaces_document_id")
    private VerificationDocument replacesDocument;

    @Column(name = "replaced_at")
    private OffsetDateTime replacedAt;

    @Column(name = "asset_deleted_at")
    private OffsetDateTime assetDeletedAt;

    protected VerificationDocument() {
        // Required by JPA
    }

    public static VerificationDocument stored(VerificationDocumentUploadOperation operation, String assetId) {
        VerificationDocument document = new VerificationDocument();
        document.verificationApplication = operation.getVerificationApplication();
        document.documentType = operation.getDocumentType();
        document.fileName = operation.getFileName();
        document.objectKey = operation.getObjectKey();
        document.contentType = "application/pdf";
        document.sizeBytes = operation.getSizeBytes();
        document.contentSha256 = operation.getContentSha256();
        document.storageProvider = operation.getStorageProvider();
        document.providerAssetId = assetId;
        document.resourceType = "image";
        document.deliveryType = "authenticated";
        document.documentStatus = VerificationDocumentStatus.ACTIVE;
        document.replacesDocument = operation.getReplacesDocument();
        return document;
    }

    public void markReplaced() {
        if (documentStatus != VerificationDocumentStatus.ACTIVE) {
            throw new IllegalStateException("Only an active document can be replaced");
        }
        documentStatus = VerificationDocumentStatus.REPLACED;
        replacedAt = OffsetDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        if (uploadedAt == null) {
            uploadedAt = OffsetDateTime.now();
        }
    }

    public VerificationDocumentStatus getDocumentStatus() {
        return documentStatus;
    }

    public String getStorageProvider() {
        return storageProvider;
    }

    public String getProviderAssetId() {
        return providerAssetId;
    }

    public String getResourceType() {
        return resourceType;
    }

    public String getDeliveryType() {
        return deliveryType;
    }

    public String getContentSha256() {
        return contentSha256;
    }

    public VerificationDocument getReplacesDocument() {
        return replacesDocument;
    }

    public OffsetDateTime getReplacedAt() {
        return replacedAt;
    }

    public OffsetDateTime getAssetDeletedAt() {
        return assetDeletedAt;
    }

    public UUID getId() {
        return id;
    }

    public VerificationApplication getVerificationApplication() {
        return verificationApplication;
    }

    public String getDocumentType() {
        return documentType;
    }

    public String getFileName() {
        return fileName;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public OffsetDateTime getUploadedAt() {
        return uploadedAt;
    }
}
