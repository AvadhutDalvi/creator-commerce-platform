package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.identity.security.JwtService;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignApplicationSecurityIntegrationTest extends CampaignPostgresFixture {
    private static final String MINE = "/api/creator/applications";

    private JsonNode submit(UUID id, String token, int expected) throws Exception {
        return data(mvc.perform(post(DISCOVERY + "/" + id + "/applications").header("Authorization", token)
                .contentType("application/json").content("{\"message\":\"  plain\\r\\ntext  \"}")), expected);
    }

    private JsonNode history(String path, String token) throws Exception {
        return data(mvc.perform(get(path).header("Authorization", token))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0")), 200);
    }

    private void denied(String token, boolean business, int code) throws Exception {
        String path = business ? ROOT + "/" + UUID.randomUUID() + "/applications" : MINE;
        var requests = new ArrayList<>(List.of(get(path), get(path + "/" + UUID.randomUUID())));
        if (!business) requests.add(post(DISCOVERY + "/" + UUID.randomUUID() + "/applications")
                .contentType("application/json").content("{}"));
        for (var request : requests) {
            if (token != null) request.header("Authorization", token);
            mvc.perform(request).andExpect(status().is(code)).andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void persistedIdentityAndJwt(boolean business) throws Exception {
        prepareCreator();
        var actor = business ? owner : creator;
        denied(null, business, 401);
        denied("Bearer invalid", business, 401);
        denied("Bearer " + new JwtService(Base64.getEncoder().encodeToString(new byte[32]), -60000)
                .generateToken(actor), business, 401);
        denied(business ? creatorBearer : bearer, business, 403);
        denied(auth(user(UserRole.ADMIN)), business, 403);
        var missing = user(business ? UserRole.BUSINESS_OWNER : UserRole.CREATOR);
        var token = auth(missing);
        denied(token, business, 404);
        users.deleteById(missing.getId());
        denied(token, business, 403);
        db.update("update users set is_active=false where id=?", actor.getId());
        denied(business ? bearer : creatorBearer, business, 403);
        db.update("update users set is_active=true,role='ADMIN' where id=?", actor.getId());
        denied(business ? bearer : creatorBearer, business, 403);
    }

    @Test
    void ownershipAndEmptyCampaigns() throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        String id = submit(campaign, creatorBearer, 201).get("id").stringValue();
        String empty = ROOT + "/" + draft() + "/applications";
        assertTrue(history(empty, bearer).get("items").isEmpty());
        String path = ROOT + "/" + campaign + "/applications";
        var foreign = user(UserRole.BUSINESS_OWNER);
        profile(foreign);
        for (String url : List.of(path, empty, path + "/" + id, ROOT + "/" + UUID.randomUUID() + "/applications")) {
            mvc.perform(get(url).header("Authorization", auth(foreign))).andExpect(status().isNotFound());
        }
        mvc.perform(get(empty + "/" + id).header("Authorization", bearer)).andExpect(status().isNotFound());
        prepareCreator();
        assertTrue(history(MINE, creatorBearer).get("items").isEmpty());
        mvc.perform(get(MINE + "/" + id).header("Authorization", creatorBearer)).andExpect(status().isNotFound());
    }

    @Test
    void exactParticipantFieldsAndCurrentPresentation() throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        var created = data(mvc.perform(post(DISCOVERY + "/" + campaign + "/applications")
                .header("Authorization", creatorBearer).contentType("application/json").content("{}")), 201);
        assertEquals(Set.of("id","campaignId","status","message","appliedAt"), created.propertyNames());
        assertTrue(created.get("message").isNull());
        String id = created.get("id").stringValue();
        db.update("update creator_profiles set username='changed',profile_image_url=null where user_id=?", creator.getId());
        db.update("update business_profiles set business_name='Studio' where id=?", profile);
        String path = ROOT + "/" + campaign + "/applications";
        for (String root : List.of(MINE, path)) {
            boolean personal = root.equals(MINE);
            String token = personal ? creatorBearer : bearer;
            var page = history(root, token);
            assertEquals(Set.of("items","page","size","totalElements","totalPages"), page.propertyNames());
            assertEquals(0, page.get("page").intValue());
            assertEquals(20, page.get("size").intValue());
            var row = page.get("items").get(0);
            var detail = history(root + "/" + id, token);
            var keys = new HashSet<>(Set.of("id","campaignId","status","appliedAt"));
            if (personal) {
                keys.addAll(List.of("campaignTitle","businessName"));
                assertEquals("Studio", row.get("businessName").stringValue());
            } else {
                keys.add("creator");
                assertEquals(Set.of("username","profileImageUrl"), row.get("creator").propertyNames());
                assertEquals("changed", row.get("creator").get("username").stringValue());
                assertTrue(row.get("creator").get("profileImageUrl").isNull());
            }
            assertEquals(keys, row.propertyNames());
            for (String key : keys) assertEquals(row.get(key), detail.get(key));
            keys.add("message");
            assertEquals(keys, detail.propertyNames());
            assertTrue(detail.get("message").isNull());
            for (String secret : List.of(owner.getId().toString(), creator.getId().toString(), profile.toString(),
                    "@example.test", "Fixture", "CAMPAIGN_APPLICATION_SUBMITTED")) {
                assertFalse((page.toString() + detail + created).contains(secret));
            }
        }
    }

    @Test
    void hiddenCampaignAndUnavailablePresentationsRetainHistory() throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        String id = submit(campaign, creatorBearer, 201).get("id").stringValue();
        String path = ROOT + "/" + campaign + "/applications";
        db.update("update campaigns set start_date='2000-01-01',end_date='2000-01-01' where id=?", campaign);
        submit(campaign, creatorBearer, 404);
        assertEquals(id, history(MINE, creatorBearer).get("items").get(0).get("id").stringValue());
        db.update("update campaigns set status='PAUSED',title=' ',category_id=? where id=?", newCategory(), campaign);
        db.update("delete from verification_applications where business_profile_id=?", profile);
        db.update("update users set is_active=false where id=?", owner.getId());
        var detail = history(MINE + "/" + id, creatorBearer);
        assertTrue(detail.get("campaignTitle").isNull());
        assertTrue(detail.get("businessName").isNull());
        db.update("update users set is_active=true where id=?", owner.getId());
        for (String change : List.of("is_active=false", "is_active=true,role='BUSINESS_OWNER'")) {
            db.update("update users set " + change + " where id=?", creator.getId());
            assertTrue(history(path, bearer).get("items").get(0).get("creator").isNull());
            assertTrue(history(path + "/" + id, bearer).get("creator").isNull());
        }
    }
}
