package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CampaignQueryServiceTest {
    private final CampaignActorResolver actors = mock(CampaignActorResolver.class);
    private final CampaignRepository repo = mock(CampaignRepository.class);
    private final CampaignQueryService reads = new CampaignQueryService(actors, repo, new CampaignMapper());

    @Test
    void rejectsOffsetOverflowBeforeCallingRepository() {
        assertThrows(IllegalArgumentException.class, () -> reads.list(Integer.MAX_VALUE, 2));
        verifyNoInteractions(repo, actors);
    }

    @Test
    void scopedLookupAndMaximumOffset() {
        var profile = mock(BusinessProfile.class);
        UUID owner = UUID.randomUUID(), id = UUID.randomUUID();
        when(profile.getId()).thenReturn(owner);
        when(actors.resolve()).thenReturn(new CampaignActorResolver.Owner(mock(User.class), profile));
        var page = PageRequest.of(Integer.MAX_VALUE, 1);
        when(repo.findByBusinessProfileIdOrderByCreatedAtDescIdDesc(owner, page))
                .thenReturn(Page.<Campaign>empty(page));
        assertTrue(reads.list(Integer.MAX_VALUE, 1).items().isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> reads.detail(id));
        verify(repo).findByIdAndBusinessProfileId(id, owner);
    }
}
