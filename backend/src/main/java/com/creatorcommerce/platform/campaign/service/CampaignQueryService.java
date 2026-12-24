package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.CampaignPageResponse;
import com.creatorcommerce.platform.campaign.dto.CampaignResponse;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignQueryService {
    private final CampaignActorResolver actors;
    private final CampaignRepository campaigns;
    private final CampaignMapper mapper;

    public CampaignQueryService(CampaignActorResolver actors, CampaignRepository campaigns, CampaignMapper mapper) {
        this.actors = actors;
        this.campaigns = campaigns;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CampaignResponse detail(UUID id) {
        var owner = actors.resolve();
        return campaigns.findByIdAndBusinessProfileId(id, owner.profile().getId())
                .map(mapper::detail).orElseThrow(() -> new ResourceNotFoundException("Campaign not found"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CampaignPageResponse list(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid campaign pagination");
        }
        var owner = actors.resolve();
        var result = campaigns.findByBusinessProfileIdOrderByCreatedAtDescIdDesc(
                owner.profile().getId(), PageRequest.of(page, size));
        return new CampaignPageResponse(result.stream().map(mapper::summary).toList(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }
}
