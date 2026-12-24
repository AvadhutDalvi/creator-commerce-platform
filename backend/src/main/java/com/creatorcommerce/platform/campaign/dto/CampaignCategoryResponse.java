package com.creatorcommerce.platform.campaign.dto;

import java.util.UUID;

public record CampaignCategoryResponse(UUID id, String name, String slug, boolean active) {}
