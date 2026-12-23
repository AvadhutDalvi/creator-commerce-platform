package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.dto.ChecklistItemSummaryResponse;
import com.creatorcommerce.platform.businessverification.dto.ChecklistVersionSummaryResponse;
import com.creatorcommerce.platform.businessverification.dto.VerificationDecisionSummaryResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class BusinessVerificationApplicationMapper {

    public BusinessVerificationApplicationResponse toApplicationResponse(
            VerificationApplication application,
            List<ChecklistItem> checklistItems,
            long documentCount,
            List<VerificationDecision> decisions
    ) {
        UUID businessProfileId = application.getBusinessProfile() != null
                ? application.getBusinessProfile().getId()
                : null;
        UUID previousApplicationId = application.getPreviousApplication() != null
                ? application.getPreviousApplication().getId()
                : null;

        ChecklistVersionSummaryResponse checklistSummary = toChecklistSummary(
                application.getChecklistVersion(),
                checklistItems
        );

        List<VerificationDecisionSummaryResponse> decisionSummaries = decisions == null
                ? List.of()
                : decisions.stream()
                        .map(BusinessVerificationApplicationMapper::toDecisionSummary)
                        .toList();

        return new BusinessVerificationApplicationResponse(
                application.getId(),
                businessProfileId,
                application.getAccountType(),
                application.getStatus(),
                previousApplicationId,
                checklistSummary,
                documentCount,
                decisionSummaries,
                application.getSubmittedAt(),
                application.getReviewedAt(),
                application.getCreatedAt(),
                application.getUpdatedAt()
        );
    }

    private static ChecklistVersionSummaryResponse toChecklistSummary(
            ChecklistVersion version,
            List<ChecklistItem> items
    ) {
        if (version == null) {
            return null;
        }

        List<ChecklistItemSummaryResponse> itemSummaries = items == null
                ? List.of()
                : items.stream()
                        .map(BusinessVerificationApplicationMapper::toChecklistItemSummary)
                        .toList();

        return new ChecklistVersionSummaryResponse(
                version.getId(),
                version.getVersionNumber(),
                version.getStatus(),
                version.getTitle(),
                version.getDescription(),
                version.getActivatedAt(),
                itemSummaries
        );
    }

    private static ChecklistItemSummaryResponse toChecklistItemSummary(ChecklistItem item) {
        return new ChecklistItemSummaryResponse(
                item.getId(),
                item.getDocumentType(),
                item.getDisplayName(),
                item.getDescription(),
                item.isRequired(),
                item.getDisplayOrder()
        );
    }

    private static VerificationDecisionSummaryResponse toDecisionSummary(VerificationDecision decision) {
        return new VerificationDecisionSummaryResponse(
                decision.getId(),
                decision.getDecision(),
                decision.getRemarks(),
                decision.getCreatedAt(),
                decision.getSubmission() == null ? null : decision.getSubmission().getId(),
                decision.getSubmission() == null ? null : decision.getSubmission().getSubmissionNumber()
        );
    }
}
