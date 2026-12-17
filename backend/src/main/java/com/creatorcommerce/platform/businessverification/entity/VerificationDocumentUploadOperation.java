package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

import static com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus.*;

@Entity
@Table(name = "verification_document_upload_operations")
public class VerificationDocumentUploadOperation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_application_id", nullable = false)
    private VerificationApplication verificationApplication;

    @Column(name = "document_type", length = 60, nullable = false)
    private String documentType;

    @Column(name = "idempotency_key", nullable = false)
    private UUID idempotencyKey;

    @Column(name = "request_fingerprint", length = 64, nullable = false)
    private String requestFingerprint;

    @Column(name = "file_name", length = 255, nullable = false)
    private String fileName;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "content_sha256", length = 64, nullable = false)
    private String contentSha256;

    @Column(name = "storage_provider", length = 30, nullable = false)
    private String storageProvider;

    @Column(name = "object_key", length = 255, nullable = false)
    private String objectKey;

    @Column(name = "provider_asset_id")
    private String providerAssetId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaces_document_id")
    private VerificationDocument replacesDocument;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verification_document_id")
    private VerificationDocument verificationDocument;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 32, nullable = false)
    private VerificationUploadOperationStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "failure_category", length = 40)
    private String failureCategory;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "next_attempt_at")
    private OffsetDateTime nextAttemptAt;

    @Column(name = "locked_until")
    private OffsetDateTime lockedUntil;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    protected VerificationDocumentUploadOperation() {
    }

    public VerificationDocumentUploadOperation(
            VerificationApplication application, String documentType, UUID idempotencyKey,
            String requestFingerprint, String fileName, long sizeBytes, String contentSha256,
            String objectKey, VerificationDocument replacesDocument
    ) {
        this.verificationApplication = application;
        this.documentType = documentType;
        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.contentSha256 = contentSha256;
        this.objectKey = objectKey;
        this.replacesDocument = replacesDocument;
        storageProvider = "CLOUDINARY";
        status = RESERVED;
    }

    @PrePersist
    private void onCreate() {
        createdAt = updatedAt = OffsetDateTime.now();
    }

    @PreUpdate
    private void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    public void recordAttempt(OffsetDateTime leaseUntil) {
        if (completedAt != null) {
            throw new IllegalStateException("Operation already finished");
        }
        if (status == RESERVED) {
            status = UPLOADING;
        }
        attemptCount++;
        lockedUntil = leaseUntil;
        nextAttemptAt = null;
    }

    public void requireReconciliation(String category, String code, OffsetDateTime retryAt) {
        status = RECONCILIATION_REQUIRED;
        failureCategory = category;
        failureCode = code;
        nextAttemptAt = retryAt;
        lockedUntil = null;
    }

    public void requireCleanup(String assetId, String category, String code, OffsetDateTime retryAt) {
        requireReconciliation(category, code, retryAt);
        providerAssetId = assetId;
        status = CLEANUP_PENDING;
    }

    public void complete(VerificationDocument document) {
        verificationDocument = document;
        providerAssetId = document.getProviderAssetId();
        failureCategory = null;
        failureCode = null;
        finish(COMPLETED);
    }

    public void fail(String category, String code) {
        failureCategory = category;
        failureCode = code;
        finish(FAILED);
    }

    public void markCleanedUp() {
        finish(CLEANED_UP);
    }

    private void finish(VerificationUploadOperationStatus outcome) {
        status = outcome;
        completedAt = OffsetDateTime.now();
        lockedUntil = null;
        nextAttemptAt = null;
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

    public UUID getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public String getFileName() {
        return fileName;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getContentSha256() {
        return contentSha256;
    }

    public String getStorageProvider() {
        return storageProvider;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getProviderAssetId() {
        return providerAssetId;
    }

    public VerificationDocument getReplacesDocument() {
        return replacesDocument;
    }

    public VerificationDocument getVerificationDocument() {
        return verificationDocument;
    }

    public VerificationUploadOperationStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public String getFailureCategory() {
        return failureCategory;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public OffsetDateTime getLockedUntil() {
        return lockedUntil;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }
}
