package com.creatorcommerce.platform.businessverification.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementType;

import java.util.UUID;

public record ChecklistItemSummaryResponse(
        UUID id,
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
