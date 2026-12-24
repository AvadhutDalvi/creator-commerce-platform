package com.creatorcommerce.platform.campaign.dto;

import java.util.List;

public record CampaignPageResponse(List<CampaignSummaryResponse> items, int page, int size,
                                   long totalElements, int totalPages) {}
