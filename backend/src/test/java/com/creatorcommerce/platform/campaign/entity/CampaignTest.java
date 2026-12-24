package com.creatorcommerce.platform.campaign.entity;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.enums.CampaignStatus;
import com.creatorcommerce.platform.category.entity.Category;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CampaignTest {
    private final UUID id = UUID.randomUUID();

    private CreateCampaignDraftRequest form(String title, String description, long budget, int count) {
        var past = LocalDate.of(2001, 1, 1);
        return new CreateCampaignDraftRequest(title, description, id, budget, "INR", count, past, past);
    }

    @Test
    void boundariesAfterTrimmingAndNoPerCreatorMinimum() {
        assertEquals("a", form(" a ", " b ", 1, 100).title());
        var max = form("x".repeat(200), "y".repeat(5000), 1_000_000_000, 1);
        assertEquals(5000, max.description().length());
        for (String title : new String[]{"", "\t\u00a0", "x".repeat(201)})
            assertThrows(IllegalArgumentException.class, () -> form(title, "b", 1, 1));
        for (String description : new String[]{"", "  ", "x".repeat(5001)})
            assertThrows(IllegalArgumentException.class, () -> form("a", description, 1, 1));
        for (long value : new long[]{0, 1_000_000_001L})
            assertThrows(IllegalArgumentException.class, () -> form("a", "b", value, 1));
        for (int count : new int[]{0, 101})
            assertThrows(IllegalArgumentException.class, () -> form("a", "b", 1, count));
    }

    @Test
    void startsDraftAndRejectsInactiveOrDifferentSelection() {
        var fields = form("A", "B", 10, 2);
        var category = mock(Category.class);
        var owner = mock(BusinessProfile.class);
        when(category.getId()).thenReturn(id);
        when(category.isActive()).thenReturn(true);
        var campaign = Campaign.createDraft(owner, category, fields);
        assertSame(owner, campaign.getBusinessProfile());
        assertEquals(CampaignStatus.DRAFT, campaign.getStatus());
        when(category.isActive()).thenReturn(false);
        assertThrows(IllegalArgumentException.class, () -> campaign.updateDraft(category, fields));
        when(category.isActive()).thenReturn(true);
        when(category.getId()).thenReturn(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class, () -> campaign.updateDraft(category, fields));
    }
}
