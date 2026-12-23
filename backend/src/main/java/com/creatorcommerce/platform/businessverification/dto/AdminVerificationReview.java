package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AdminVerificationReview {
    private AdminVerificationReview() {}

    public record Page(List<Summary> items, int page, int size, long totalElements, long totalPages) {}

    public record Summary(UUID applicationId, VerificationApplicationStatus status,
                          UUID businessProfileId, String currentBusinessName,
                          UUID submissionId, int submissionNumber, Instant submittedAt,
                          UUID checklistVersionId, int checklistVersionNumber, int evidenceCount) {}

    public record Detail(UUID applicationId, VerificationApplicationStatus status,
                         CurrentProfile currentBusinessProfile, Submission submission) {}

    public record CurrentProfile(UUID businessProfileId, String businessName, String industry, String location) {}

    public record Submission(UUID submissionId, int submissionNumber, Instant submittedAt,
                             UUID checklistVersionId, int checklistVersionNumber, String checklistTitle,
                             List<ChecklistItemSummaryResponse> requirements, List<Evidence> evidence) {}

    public record Evidence(UUID documentId, UUID checklistItemId, String documentType,
                           long sizeBytes, Instant uploadedAt) {}
}
