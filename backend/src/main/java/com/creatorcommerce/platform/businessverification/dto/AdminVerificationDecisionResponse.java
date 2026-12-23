package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;

import java.time.OffsetDateTime;
import java.util.UUID;

public record AdminVerificationDecisionResponse(UUID decisionId, UUID applicationId, UUID submissionId,
        int submissionNumber, VerificationDecisionType decision, VerificationApplicationStatus status,
        String remarks, OffsetDateTime reviewedAt) {}
