package com.creatorcommerce.platform.businessverification.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementType;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementsSource;

import java.util.List;
import java.util.UUID;

public record BusinessVerificationRequirementsResponse(
        VerificationRequirementsSource source,
        UUID applicationId,
        UUID checklistVersionId,
        int versionNumber,
        String title,
        String description,
        List<Item> items
) {
    public record Item(
            String documentType,
            String displayName,
            String description,
            boolean required,
            int displayOrder
    ) {
        @JsonProperty("requirementType")
        public VerificationRequirementType requirementType() {
            return VerificationRequirementType.fromRequired(required);
        }
    }
}
