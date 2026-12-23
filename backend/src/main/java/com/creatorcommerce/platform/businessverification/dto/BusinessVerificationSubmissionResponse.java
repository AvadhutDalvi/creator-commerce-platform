package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import java.time.Instant;
import java.util.UUID;

public record BusinessVerificationSubmissionResponse(
        UUID applicationId, UUID submissionId, int submissionNumber,
        VerificationApplicationStatus status, Instant submittedAt, int documentCount) {}
