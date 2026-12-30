package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest;
import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.*;
import com.creatorcommerce.platform.campaign.repository.CampaignApplicationQueryRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignApplicationQueryService {
    private final CampaignCreatorResolver creators;
    private final CampaignActorResolver owners;
    private final CampaignApplicationQueryRepository queries;

    public CampaignApplicationQueryService(CampaignCreatorResolver creators, CampaignActorResolver owners,
                                           CampaignApplicationQueryRepository queries) {
        this.creators = creators;
        this.owners = owners;
        this.queries = queries;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<CreatorSummary> applications(CampaignApplicationPageRequest page) {
        UUID profile = creators.resolve().profileId();
        return new Page<>(queries.applications(profile, page), page, queries.applicationCount(profile));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CreatorDetail application(UUID id) {
        UUID profile = creators.resolve().profileId();
        return queries.application(profile, id)
                .orElseThrow(() -> new ResourceNotFoundException("Campaign application not found"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<BusinessSummary> applicants(UUID campaign, CampaignApplicationPageRequest page) {
        UUID profile = owners.resolve().profile().getId();
        if (!queries.owns(profile, campaign)) throw new ResourceNotFoundException("Campaign not found");
        return new Page<>(queries.applicants(profile, campaign, page), page, queries.applicantCount(profile, campaign));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BusinessDetail applicant(UUID campaign, UUID id) {
        UUID profile = owners.resolve().profile().getId();
        return queries.applicant(profile, campaign, id)
                .orElseThrow(() -> new ResourceNotFoundException("Campaign application not found"));
    }
}
