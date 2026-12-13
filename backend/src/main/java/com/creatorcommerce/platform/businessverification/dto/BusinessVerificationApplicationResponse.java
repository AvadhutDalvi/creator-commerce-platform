package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record BusinessVerificationApplicationResponse(
        UUID id,
        UUID businessProfileId,
        VerificationAccountType accountType,
        VerificationApplicationStatus status,
        UUID previousApplicationId,
        ChecklistVersionSummaryResponse checklistVersion,
        long documentCount,
        List<VerificationDecisionSummaryResponse> decisions,
        OffsetDateTime submittedAt,
        OffsetDateTime reviewedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
