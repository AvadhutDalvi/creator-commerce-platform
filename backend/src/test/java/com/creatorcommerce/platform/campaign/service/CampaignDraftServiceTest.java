package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.dto.UpdateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CampaignDraftServiceTest {
    private final CampaignActorResolver actors = mock(CampaignActorResolver.class);
    private final CampaignRepository repo = mock(CampaignRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final CampaignMapper mapper = mock(CampaignMapper.class);
    private final CampaignDraftService writes = new CampaignDraftService(actors, repo, mapper, em, new CampaignCategoryGuard(em));
    private final UUID profile = UUID.randomUUID(), id = UUID.randomUUID(), category = UUID.randomUUID();
    private final BusinessProfile business = mock(BusinessProfile.class);
    private final CampaignActorResolver.Owner owner = new CampaignActorResolver.Owner(mock(User.class), business);
    private final UpdateCampaignDraftRequest request = new UpdateCampaignDraftRequest(
            new CreateCampaignDraftRequest("A", "B", category, 1, "INR", 1,
                    LocalDate.EPOCH, LocalDate.EPOCH), 0);

    CampaignDraftServiceTest() {
        when(business.getId()).thenReturn(profile);
        when(actors.resolve()).thenReturn(owner);
    }

    @Test
    void missingRowStopsBeforeCategoryLookup() {
        assertThrows(ResourceNotFoundException.class, () -> writes.update(id, request));
        verify(repo).lockOwned(id, profile);
        verifyNoInteractions(em, mapper);
    }

    @Test
    void staleEditStopsBeforeSelectionOrMutation() {
        var row = mock(Campaign.class);
        when(row.getBusinessProfile()).thenReturn(business);
        when(row.getVersion()).thenReturn(1L);
        when(repo.lockOwned(id, profile)).thenReturn(Optional.of(row));
        assertThrows(ResourceConflictException.class, () -> writes.update(id, request));
        var order = inOrder(repo, em, actors, row);
        order.verify(repo).lockOwned(id, profile);
        order.verify(em).refresh(row, LockModeType.PESSIMISTIC_WRITE);
        order.verify(actors).revalidate(owner);
        order.verify(row).requireDraft();
        order.verify(row).getVersion();
        verify(em, never()).find(Category.class, category, LockModeType.PESSIMISTIC_READ);
        verify(row, never()).updateDraft(any(), any());
        verify(repo, never()).flush();
    }
}
