package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus;

import java.util.UUID;

/** A replay identifies the original result even after a later replacement. No asset access is granted. */
public record DocumentUploadResult(UUID operationId, VerificationUploadOperationStatus status, UUID documentId) {
}
