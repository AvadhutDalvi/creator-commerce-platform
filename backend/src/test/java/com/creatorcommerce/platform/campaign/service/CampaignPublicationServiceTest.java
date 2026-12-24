package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.campaign.dto.PublishCampaignRequest;
import com.creatorcommerce.platform.campaign.entity.Campaign;
import com.creatorcommerce.platform.campaign.repository.CampaignPublicationAudit;
import com.creatorcommerce.platform.campaign.repository.CampaignRepository;
import com.creatorcommerce.platform.category.entity.Category;
import com.creatorcommerce.platform.identity.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CampaignPublicationServiceTest {
    private final CampaignActorResolver actors = mock(CampaignActorResolver.class);
    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final VerificationApplicationRepository applications = mock(VerificationApplicationRepository.class);
    private final CampaignCategoryGuard categories = mock(CampaignCategoryGuard.class);
    private final CampaignPublicationTime time = mock(CampaignPublicationTime.class);
    private final CampaignPublicationAudit audit = mock(CampaignPublicationAudit.class);
    private final CampaignMapper mapper = mock(CampaignMapper.class);
    private final CampaignPublicationService service = new CampaignPublicationService(
            actors, campaigns, em, applications, categories, time, audit, mapper);
    private final UUID id = UUID.randomUUID();
    private final Campaign row = mock(Campaign.class);

    @Test
    void invalidPersistedValuesStopBeforeClockMutationOrAudit() {
        var profile = mock(BusinessProfile.class);
        var owner = new CampaignActorResolver.Owner(mock(User.class), profile);
        var category = mock(Category.class);
        when(profile.getId()).thenReturn(UUID.randomUUID());
        when(category.getId()).thenReturn(UUID.randomUUID());
        when(actors.resolve()).thenReturn(owner);
        when(campaigns.lockOwned(id, profile.getId())).thenReturn(Optional.of(row));
        when(row.getBusinessProfile()).thenReturn(profile);
        when(row.getCategory()).thenReturn(category);
        when(applications.existsByBusinessProfileIdAndAccountTypeAndStatus(any(), any(), any())).thenReturn(true);
        when(row.getCurrency()).thenReturn("INR");
        when(row.getDescription()).thenReturn("Description");
        when(row.getTitle()).thenReturn("Title");
        when(row.getBudgetMinor()).thenReturn(1L);
        when(row.getMaxCreators()).thenReturn(1);
        when(row.getStartDate()).thenReturn(LocalDate.EPOCH);
        when(row.getEndDate()).thenReturn(LocalDate.EPOCH);
        when(row.getBudgetMinor()).thenReturn(0L);
        invalid();
        when(row.getBudgetMinor()).thenReturn(1L);
        when(row.getMaxCreators()).thenReturn(0);
        invalid();
        when(row.getMaxCreators()).thenReturn(1);
        when(row.getEndDate()).thenReturn(null, LocalDate.EPOCH.minusDays(1), LocalDate.EPOCH);
        invalid();
        invalid();
        for (String title : new String[]{null, "\ud800", "a".repeat(201)}) {
            when(row.getTitle()).thenReturn(title);
            invalid();
        }
        var order = inOrder(em, actors, applications, categories);
        order.verify(em).refresh(row, LockModeType.PESSIMISTIC_WRITE);
        order.verify(actors).revalidate(owner);
        order.verify(applications).existsByBusinessProfileIdAndAccountTypeAndStatus(any(), any(), any());
        order.verify(categories).activeCategory(category.getId());
        verify(row, never()).publish(anyLong(), any());
        verify(campaigns, never()).flush();
        verifyNoInteractions(time, audit, mapper);
    }

    private void invalid() {
        assertThrows(IllegalArgumentException.class, () -> service.publish(id, new PublishCampaignRequest(0)));
    }
}
