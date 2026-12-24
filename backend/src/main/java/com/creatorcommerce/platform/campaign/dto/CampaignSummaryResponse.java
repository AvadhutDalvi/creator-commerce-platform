package com.creatorcommerce.platform.campaign.dto;

import com.creatorcommerce.platform.campaign.enums.CampaignStatus;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CampaignSummaryResponse(
        UUID id, String title, CampaignCategoryResponse category,
        long budgetMinor, String currency, int maxCreators, LocalDate startDate, LocalDate endDate,
        CampaignStatus status, long version, OffsetDateTime createdAt, OffsetDateTime updatedAt
) {}
