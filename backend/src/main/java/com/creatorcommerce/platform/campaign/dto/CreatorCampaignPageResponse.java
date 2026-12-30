package com.creatorcommerce.platform.campaign.dto;

import java.util.List;

public record CreatorCampaignPageResponse(List<CreatorCampaignSummaryResponse> items, int page, int size,
                                          long totalElements, long totalPages) {
    public CreatorCampaignPageResponse {
        items = List.copyOf(items);
    }
}
