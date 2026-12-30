package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest;
import com.creatorcommerce.platform.campaign.dto.CreatorCampaignDetailResponse;
import com.creatorcommerce.platform.campaign.dto.CreatorCampaignPageResponse;
import com.creatorcommerce.platform.campaign.repository.CampaignDiscoveryRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignDiscoveryService {
    private final CampaignCreatorResolver creators;
    private final CampaignPublicationTime time;
    private final CampaignDiscoveryRepository campaigns;

    public CampaignDiscoveryService(CampaignCreatorResolver creators, CampaignPublicationTime time,
                                    CampaignDiscoveryRepository campaigns) {
        this.creators = creators;
        this.time = time;
        this.campaigns = campaigns;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CreatorCampaignPageResponse list(CampaignDiscoveryRequest request) {
        creators.requireCreator();
        var today = time.businessDate();
        var items = campaigns.summaries(today, request);
        long total = campaigns.count(today, request);
        long pages = total == 0 ? 0 : 1 + (total - 1) / request.size();
        return new CreatorCampaignPageResponse(items, request.page(), request.size(), total, pages);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CreatorCampaignDetailResponse detail(UUID id) {
        creators.requireCreator();
        return campaigns.detail(time.businessDate(), id)
                .orElseThrow(() -> new ResourceNotFoundException("Campaign not found"));
    }
}
