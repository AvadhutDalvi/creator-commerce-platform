package com.creatorcommerce.platform.campaign.entity;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.enums.CampaignStatus;
import com.creatorcommerce.platform.category.entity.Category;
import org.junit.jupiter.api.Test;

import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.OffsetDateTime;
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
    void publicationRequiresTimestampAndIncrementableDraft() {
        var category = mock(Category.class);
        when(category.getId()).thenReturn(id);
        when(category.isActive()).thenReturn(true);
        var campaign = Campaign.createDraft(mock(BusinessProfile.class), category, form("A", "B", 1, 1));
        var now = OffsetDateTime.parse("2026-01-01T00:00Z");
        ReflectionTestUtils.setField(campaign, "version", Long.MAX_VALUE);
        assertThrows(ResourceConflictException.class, () -> campaign.publish(Long.MAX_VALUE, now));
        ReflectionTestUtils.setField(campaign, "version", 0L);
        assertThrows(NullPointerException.class, () -> campaign.publish(0, null));
        assertNull(campaign.getPublishedAt());
        assertEquals(CampaignStatus.DRAFT, campaign.getStatus());
        campaign.publish(0, now);
        assertThrows(ResourceConflictException.class, () -> campaign.publish(0, now.plusDays(1)));
        assertEquals(now, campaign.getPublishedAt());
        assertEquals(CampaignStatus.PUBLISHED, campaign.getStatus());
        assertEquals(0L, campaign.getVersion());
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
