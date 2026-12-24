package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CampaignPublicationSecurityIntegrationTest extends CampaignPostgresFixture {
    @Test
    void authenticationAndRoles() throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        mvc.perform(post(ROOT + "/" + id + "/publish").contentType("application/json"))
                .andExpect(status().isUnauthorized());
        bearer = "Bearer invalid";
        publish(id, 0).andExpect(status().isUnauthorized());
        bearer = "Bearer " + new JwtService(Base64.getEncoder().encodeToString(new byte[32]), -60000).generateToken(owner);
        publish(id, 0).andExpect(status().isUnauthorized());
        for (var role : new UserRole[]{UserRole.ADMIN, UserRole.CREATOR}) {
            bearer = auth(user(role));
            publish(id, 0).andExpect(status().isForbidden());
        }
        assertDenied(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"role='CREATOR'", "is_active=false"})
    void persistedAccountOverridesToken(String change) throws Exception {
        historical("APPROVED");
        UUID id = readyDraft();
        db.update("update users set " + change + " where id=?", owner.getId());
        publish(id, 0).andExpect(status().isForbidden());
        assertDenied(id);
    }

    @Test
    void lookupBeforeVerificationAndNoForeignApproval() throws Exception {
        UUID id = readyDraft();
        publish(UUID.randomUUID(), 0).andExpect(status().isNotFound());
        var other = user(UserRole.BUSINESS_OWNER);
        bearer = auth(other);
        publish(id, 0).andExpect(status().isNotFound());
        users.deleteById(other.getId());
        publish(id, 0).andExpect(status().isForbidden());
        var foreign = user(UserRole.BUSINESS_OWNER);
        UUID foreignProfile = profile(foreign);
        bearer = auth(foreign);
        publish(id, 0).andExpect(status().isNotFound());
        db.update("""
                insert into verification_applications(user_id,business_profile_id,account_type,status,submitted_at)
                values (?,?,'BUSINESS','APPROVED',now()),(?,null,'CREATOR','APPROVED',now())
                """, foreign.getId(), foreignProfile, owner.getId());
        publish(id, 0).andExpect(status().isNotFound());
        bearer = auth(owner);
        publish(id, 0).andExpect(status().isForbidden());
        assertDenied(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "DRAFT", "PENDING", "NEEDS_CHANGES", "REJECTED"})
    void verificationRequiredOnlyForPublication(String state) throws Exception {
        if (!state.equals("NONE")) historical(state);
        UUID id = readyDraft();
        update(id, edit("Edited", 0)).andExpect(status().isOk());
        var before = read("/" + id);
        publish(id, 0).andExpect(status().isForbidden());
        publish(id, 1).andExpect(status().isForbidden());
        assertEquals(before, read("/" + id));
        assertEquals(0, events(id));
    }

    @Test
    void anyHistoricalBusinessApprovalSurvivesLaterRejection() throws Exception {
        historical("REJECTED");
        historical("APPROVED");
        publish(readyDraft(), 0).andExpect(status().isOk());
        historical("REJECTED");
        publish(readyDraft(), 0).andExpect(status().isOk());
    }

    private void assertDenied(UUID id) {
        assertEquals(0, events(id));
        assertTrue(db.queryForObject("""
                select status='DRAFT' and version=0 and published_at is null from campaigns where id=?
                """, Boolean.class, id));
    }
}
