package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class CampaignDraftService {
    private final CampaignActorResolver actors;
    private final CampaignRepository campaigns;
    private final CampaignMapper mapper;
    private final EntityManager em;

    public CampaignDraftService(CampaignActorResolver actors, CampaignRepository campaigns,
                                CampaignMapper mapper, EntityManager em) {
        this.actors = actors;
        this.campaigns = campaigns;
        this.mapper = mapper;
        this.em = em;
    }

    // Each successful POST creates a separate draft, including retries after a lost response.
    @Transactional
    public CampaignResponse create(CreateCampaignDraftRequest request) {
        var owner = actors.resolve();
        actors.revalidate(owner);
        var category = activeCategory(request.categoryId());
        return mapper.detail(campaigns.saveAndFlush(Campaign.createDraft(owner.profile(), category, request)));
    }

    @Transactional
    public CampaignResponse update(UUID id, UpdateCampaignDraftRequest request) {
        var owner = actors.resolve();
        // Future mutations and collaboration confirmation must lock the campaign first.
        var campaign = campaigns.lockOwned(id, owner.profile().getId())
                .orElseThrow(CampaignDraftService::missing);
        em.refresh(campaign, LockModeType.PESSIMISTIC_WRITE);
        actors.revalidate(owner);
        if (!campaign.getBusinessProfile().getId().equals(owner.profile().getId())) throw missing();
        campaign.requireDraft();
        if (campaign.getVersion() != request.version()) throw new ResourceConflictException("Stale campaign version");
        var fields = request.fields();
        campaign.updateDraft(activeCategory(fields.categoryId()), fields);
        campaigns.flush();
        return mapper.detail(campaign);
    }

    private Category activeCategory(UUID id) {
        try {
            Category category = em.find(Category.class, id, LockModeType.PESSIMISTIC_READ);
            if (category != null) {
                em.refresh(category, LockModeType.PESSIMISTIC_READ);
                if (category.isActive()) return category;
            }
        } catch (EntityNotFoundException ignored) {
            // A removed category is also an invalid selection.
        }
        throw new IllegalArgumentException("Select an active category");
    }

    private static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Campaign not found");
    }
}
