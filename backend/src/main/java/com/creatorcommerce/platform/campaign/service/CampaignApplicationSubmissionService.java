package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.Created;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignApplicationRequest;
import com.creatorcommerce.platform.campaign.repository.CampaignApplicationAudit;
import com.creatorcommerce.platform.campaign.repository.CampaignApplicationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignApplicationSubmissionService {
    private final CampaignCreatorResolver creators;
    private final CampaignApplicationRepository applications;
    private final CampaignPublicationTime time;
    private final CampaignApplicationAudit audit;

    public CampaignApplicationSubmissionService(CampaignCreatorResolver creators, CampaignApplicationRepository applications,
                                                CampaignPublicationTime time, CampaignApplicationAudit audit) {
        this.creators = creators;
        this.applications = applications;
        this.time = time;
        this.audit = audit;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, readOnly = false)
    public Created submit(UUID campaign, CreateCampaignApplicationRequest request) {
        var creator = creators.resolve();
        applications.lockParticipants(campaign, creator);
        var result = applications.insert(campaign, creator.profileId(), request.message(), time.submissionTime());
        audit.record(creator.userId(), result);
        return result;
    }
}
