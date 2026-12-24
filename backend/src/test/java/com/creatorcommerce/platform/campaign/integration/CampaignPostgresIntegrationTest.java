package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.enums.CampaignStatus;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CampaignPostgresIntegrationTest extends CampaignPostgresFixture {
    @Test
    void unverifiedOwnerCanCreateSeparateCompleteDraftsAndRepeatUnchangedPut() throws Exception {
        assertEquals(0, read("").path("totalElements").intValue());
        var created = data(create(form()), 201);
        UUID id = UUID.fromString(created.path("id").stringValue());
        assertEquals("Launch", created.path("title").stringValue());
        assertEquals("Video", created.path("description").stringValue());
        assertEquals("DRAFT", created.path("status").stringValue());
        assertEquals(0, created.get("version").intValue());
        assertTrue(created.get("publishedAt").isNull());
        assertEquals(created, read("/" + id));
        assertEquals(created, data(update(id, edit("Launch", 0)), 200));
        assertEquals(created, read("/" + id));
        assertNotEquals(id, draft());
        var page = read("");
        assertEquals(20, page.get("size").intValue());
        assertEquals(0, page.get("page").intValue());
        assertEquals(2, page.get("totalElements").intValue());
        assertEquals(2, page.get("items").size());
        assertEquals(0, read("?page=2&size=1").get("items").size());
    }

    @Test
    void legacyTextChangesOnlyOnReassignmentAndStaleEditCannotOverwrite() throws Exception {
        UUID id = draft();
        String legacy = "select category from campaigns where id=?";
        assertEquals(read("/" + id).get("category").get("slug").stringValue(), db.queryForObject(legacy, String.class, id));
        db.update("update campaigns set category=' OLD ' where id=?", id);
        var result = data(update(id, edit("New", 0)), 200);
        assertEquals(1, result.get("version").intValue());
        assertEquals(" OLD ", db.queryForObject(legacy, String.class, id));
        update(id, edit("Stale", 0)).andExpect(status().isConflict());
        assertEquals(result, read("/" + id));
        db.update("update categories set is_active=false where id=?", category);
        update(id, edit("New", 1)).andExpect(status().isBadRequest());
        category = newCategory();
        var changed = data(update(id, edit("New", 1)), 200);
        assertEquals(2, changed.get("version").intValue());
        assertEquals(changed.get("category").get("slug").stringValue(), db.queryForObject(legacy, String.class, id));
    }

    @ParameterizedTest
    @EnumSource(CampaignStatus.class)
    void historicalStatusAndInactiveCategoryReadable(CampaignStatus state) throws Exception {
        UUID id = draft();
        db.update("update campaigns set status=?,currency='USD',max_creators=101,budget_minor=1000000001 where id=?",
                state.name(), id);
        db.update("update categories set is_active=false where id=?", category);
        var row = read("/" + id);
        assertFalse(row.get("category").get("active").booleanValue());
        assertEquals("USD", row.get("currency").stringValue());
        assertEquals(state.name(), row.get("status").stringValue());
        assertEquals(state.name(), read("").get("items").get(0).get("status").stringValue());
        if (state != CampaignStatus.DRAFT) {
            update(id, edit("Denied", 0)).andExpect(status().isConflict());
            assertEquals(row, read("/" + id));
        }
    }

    @Test
    void deterministicUuidTieBreaker() throws Exception {
        draft();
        draft();
        db.update("update campaigns set created_at=now() where business_profile_id=?", profile);
        var ids = db.queryForList("select id from campaigns where business_profile_id=? order by id desc", UUID.class, profile);
        for (int page = 0; page < 2; page++) {
            var result = read("?size=1&page=" + page);
            assertEquals(2, result.get("totalPages").intValue());
            assertEquals(ids.get(page).toString(), result.get("items").get(0).get("id").stringValue());
        }
    }
}
