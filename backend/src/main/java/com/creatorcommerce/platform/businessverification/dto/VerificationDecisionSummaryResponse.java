package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;

import java.time.OffsetDateTime;
import java.util.UUID;

public record VerificationDecisionSummaryResponse(
        UUID id,
        VerificationDecisionType decision,
        String remarks,
        OffsetDateTime createdAt,
        UUID submissionId,
        Integer submissionNumber
) {
}
