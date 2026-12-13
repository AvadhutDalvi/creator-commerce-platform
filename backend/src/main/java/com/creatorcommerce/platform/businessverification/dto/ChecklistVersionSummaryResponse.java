package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ChecklistVersionSummaryResponse(
        UUID id,
        int versionNumber,
        ChecklistVersionStatus status,
        String title,
        String description,
        OffsetDateTime activatedAt,
        List<ChecklistItemSummaryResponse> items
) {
}
