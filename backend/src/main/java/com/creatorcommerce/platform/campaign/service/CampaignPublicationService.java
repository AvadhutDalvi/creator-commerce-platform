package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.campaign.dto.CampaignResponse;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.dto.PublishCampaignRequest;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.campaign.repository.CampaignPublicationAudit;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignPublicationService {
    private final CampaignActorResolver actors;
    private final CampaignRepository campaigns;
    private final EntityManager em;
    private final VerificationApplicationRepository applications;
    private final CampaignCategoryGuard categories;
    private final CampaignPublicationTime time;
    private final CampaignPublicationAudit audit;
    private final CampaignMapper mapper;

    public CampaignPublicationService(CampaignActorResolver actors, CampaignRepository campaigns, EntityManager em,
                                      VerificationApplicationRepository applications, CampaignCategoryGuard categories,
                                      CampaignPublicationTime time, CampaignPublicationAudit audit, CampaignMapper mapper) {
        this.actors = actors;
        this.campaigns = campaigns;
        this.em = em;
        this.applications = applications;
        this.categories = categories;
        this.time = time;
        this.audit = audit;
        this.mapper = mapper;
    }

    @Transactional
    public CampaignResponse publish(UUID id, PublishCampaignRequest request) {
        var owner = actors.resolve();
        UUID profile = owner.profile().getId();
        var campaign = campaigns.lockOwned(id, profile).orElseThrow(CampaignPublicationService::missing);
        em.refresh(campaign, LockModeType.PESSIMISTIC_WRITE);
        actors.revalidate(owner);
        if (!profile.equals(campaign.getBusinessProfile().getId())) throw missing();
        if (!applications.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profile, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED)) {
            throw new AccessDeniedException("Business verification approval required");
        }

        campaign.requirePublishable(request.version());
        long previous = campaign.getVersion();
        categories.activeCategory(campaign.getCategory().getId());
        validateContent(campaign);
        var publishedAt = time.forStartDate(campaign.getStartDate());
        campaign.publish(request.version(), publishedAt);
        campaigns.flush();
        audit.record(owner.user().getId(), id, previous, campaign.getVersion(), publishedAt);
        return mapper.detail(campaign);
    }

    private static void validateContent(Campaign campaign) {
        var fields = new CreateCampaignDraftRequest(campaign.getTitle(), campaign.getDescription(),
                campaign.getCategory().getId(), campaign.getBudgetMinor(), campaign.getCurrency(),
                campaign.getMaxCreators(), campaign.getStartDate(), campaign.getEndDate());
        if (!fields.title().equals(campaign.getTitle()) || !fields.description().equals(campaign.getDescription())) {
            throw new IllegalArgumentException("Correct campaign text before publication");
        }
    }

    private static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Campaign not found");
    }
}
