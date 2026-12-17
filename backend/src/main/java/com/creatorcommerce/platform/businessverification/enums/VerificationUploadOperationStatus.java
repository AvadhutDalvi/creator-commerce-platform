package com.creatorcommerce.platform.businessverification.enums;

public enum VerificationUploadOperationStatus {
    RESERVED,
    UPLOADING,
    RECONCILIATION_REQUIRED,
    COMPLETED,
    FAILED,
    CLEANUP_PENDING,
    CLEANED_UP
}
