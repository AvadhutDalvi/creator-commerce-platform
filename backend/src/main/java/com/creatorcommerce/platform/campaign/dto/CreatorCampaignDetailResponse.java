package com.creatorcommerce.platform.campaign.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CreatorCampaignDetailResponse(
        UUID id, String title, String description, String businessName, CampaignCategoryResponse category,
        long budgetMinor, String currency, int maxCreators, LocalDate startDate, LocalDate endDate,
        OffsetDateTime publishedAt
) {}
