package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationDocumentStatus;

import java.time.OffsetDateTime;
import java.util.UUID;

public record VerificationDocumentResponse(
        UUID documentId, String documentType, VerificationDocumentStatus status,
        String fileName, long sizeBytes, OffsetDateTime uploadedAt, UUID replacesDocumentId) {
}
