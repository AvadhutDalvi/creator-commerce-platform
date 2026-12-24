package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignRequestSecurityIntegrationTest extends CampaignPostgresFixture {
    @Test
    void missingInvalidAndWrongRoleAuthentication() throws Exception {
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        bearer = auth(user(UserRole.CREATOR));
        create(form()).andExpect(status().isForbidden());
        update(UUID.randomUUID(), edit("No", 0)).andExpect(status().isForbidden());
        mvc.perform(get(ROOT).header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get(ROOT + "/" + UUID.randomUUID()).header("Authorization", bearer)).andExpect(status().isForbidden());
    }

    @Test
    void signedTokenCannotBypassCurrentAccountOrProfileChecks() throws Exception {
        var other = user(UserRole.BUSINESS_OWNER);
        String original = bearer;
        bearer = auth(other);
        create(form()).andExpect(status().isNotFound());
        db.update("delete from users where id=?", other.getId());
        create(form()).andExpect(status().isForbidden());
        bearer = original;
        UUID id = draft();
        db.update("update users set is_active=false where id=?", owner.getId());
        create(form()).andExpect(status().isForbidden());
        db.update("update users set is_active=true,role='CREATOR' where id=?", owner.getId());
        update(id, edit("No", 0)).andExpect(status().isForbidden());
        mvc.perform(get(ROOT).header("Authorization", bearer)).andExpect(status().isForbidden());
    }

    @Test
    void inaccessibleCampaignsAreIndistinguishableAndExcludedFromCount() throws Exception {
        UUID foreign = draft();
        var other = user(UserRole.BUSINESS_OWNER);
        profile(other);
        bearer = auth(other);
        UUID owned = draft();
        for (UUID id : List.of(foreign, UUID.randomUUID())) {
            mvc.perform(get(ROOT + "/" + id).header("Authorization", bearer)).andExpect(status().isNotFound());
            update(id, edit("Denied", 0)).andExpect(status().isNotFound());
        }
        var page = read("?size=1");
        assertEquals(1, page.get("totalElements").longValue());
        assertEquals(owned.toString(), page.get("items").get(0).get("id").stringValue());
    }

    @Test
    void strictFieldsAndMediaTypes() throws Exception {
        UUID id = draft();
        for (String field : List.of("id","businessId","userId","businessProfileId","ownerId","status","verified",
                "moderation","createdAt","updatedAt","publishedAt","unexpected")) {
            String extra = ",\"" + field + "\":null}";
            create(form().replace("}", extra)).andExpect(status().isBadRequest());
            update(id, edit("No", 0).replace("}", extra)).andExpect(status().isBadRequest());
        }
        create(edit("No", 0)).andExpect(status().isBadRequest());
        update(id, form()).andExpect(status().isBadRequest());
        create("{").andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
        create("").andExpect(status().isBadRequest());
        mvc.perform(post(ROOT).header("Authorization", bearer).contentType("text/plain").content(form()))
                .andExpect(status().isUnsupportedMediaType());
        assertEquals(0, read("/" + id).get("version").longValue());
    }

    @Test
    void existingPaginationRepresentationsAndMaximumVersion() throws Exception {
        UUID id = draft();
        assertEquals(1, read("?page=00&size=001").get("size").intValue());
        mvc.perform(get(ROOT).param("size", "+1").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.size").value(1));
        for (String param : List.of("page", "size")) {
            mvc.perform(get(ROOT).param(param, "1", "2").header("Authorization", bearer))
                    .andExpect(status().isBadRequest());
        }
        update(id, edit("Stale", Long.MAX_VALUE)).andExpect(status().isConflict());
        assertEquals(0, read("/" + id).get("version").longValue());
    }

    @Test
    void supplementaryCodePointsAtBothLimits() throws Exception {
        String symbol = new String(Character.toChars(0x1F680));
        String title = symbol.repeat(200);
        String description = symbol.repeat(5000);
        String body = form().replace("Launch", title).replace("Video", description);
        var row = data(create(body), 201);
        assertEquals(title, row.get("title").stringValue());
        assertEquals(description, row.get("description").stringValue());
        create(body.replace(title, title + symbol)).andExpect(status().isBadRequest());
        create(form().replace("Video", description + symbol))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidPaginationIdsAndSelection() throws Exception {
        for (String param : List.of("?size=0","?size=101","?page=-1","?page=a","?page=2147483647&size=2",
                "?page=2147483648","/invalid","/1-1-1-1-1")) {
            mvc.perform(get(ROOT + param).header("Authorization", bearer)).andExpect(status().isBadRequest());
        }
        create(form().replace(category.toString(), UUID.randomUUID().toString())).andExpect(status().isBadRequest());
        db.update("update categories set is_active=false where id=?", category);
        create(form()).andExpect(status().isBadRequest());
        assertEquals(0, read("?size=100").get("items").size());
    }
}
