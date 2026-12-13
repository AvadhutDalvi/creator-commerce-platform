package com.creatorcommerce.platform.businessverification.dto;

import java.util.UUID;

public record ChecklistItemSummaryResponse(
        UUID id,
        String documentType,
        String displayName,
        String description,
        boolean required,
        int displayOrder
) {
}
