package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.category.entity.Category;
import org.springframework.stereotype.Component;

@Component
public class CampaignMapper {
    public CampaignResponse detail(Campaign c) {
        return new CampaignResponse(c.getId(), c.getTitle(), c.getDescription(), category(c.getCategory()),
                c.getBudgetMinor(), c.getCurrency(), c.getMaxCreators(), c.getStartDate(), c.getEndDate(),
                c.getStatus(), c.getVersion(), c.getCreatedAt(), c.getUpdatedAt(), c.getPublishedAt());
    }

    public CampaignSummaryResponse summary(Campaign c) {
        return new CampaignSummaryResponse(c.getId(), c.getTitle(), category(c.getCategory()),
                c.getBudgetMinor(), c.getCurrency(), c.getMaxCreators(), c.getStartDate(), c.getEndDate(),
                c.getStatus(), c.getVersion(), c.getCreatedAt(), c.getUpdatedAt());
    }

    private CampaignCategoryResponse category(Category c) {
        return new CampaignCategoryResponse(c.getId(), c.getName(), c.getSlug(), c.isActive());
    }
}
