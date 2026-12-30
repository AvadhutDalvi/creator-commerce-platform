package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignDiscoverySecurityIntegrationTest extends CampaignPostgresFixture {
    private void both(String token, int code) throws Exception {
        for (String suffix : new String[]{"", "/" + UUID.randomUUID()}) {
            var request = get(DISCOVERY + suffix);
            if (token != null) request.header("Authorization", token);
            mvc.perform(request).andExpect(status().is(code)).andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @Test
    void realAuthenticationAndCreatorAuthority() throws Exception {
        prepareCreator();
        both(null, 401);
        both("Bearer invalid", 401);
        both("Bearer " + new JwtService(Base64.getEncoder().encodeToString(new byte[32]), -60000)
                .generateToken(creator), 401);
        both(bearer, 403);
        both(auth(user(UserRole.ADMIN)), 403);
    }

    @Test
    void missingProfileAndDeletedUser() throws Exception {
        var account = user(UserRole.CREATOR);
        var token = auth(account);
        both(token, 404);
        mvc.perform(get(DISCOVERY + "/" + UUID.randomUUID()).header("Authorization", token))
                .andExpect(jsonPath("$.message").value("Creator profile not found"));
        users.deleteById(account.getId());
        both(token, 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"is_active=false", "role='BUSINESS_OWNER'"})
    void staleCreatorTokenCannotBypassPersistedState(String change) throws Exception {
        prepareCreator();
        db.update("update users set " + change + " where id=?", creator.getId());
        both(creatorBearer, 403);
    }

    @Test
    void bareProfileIsSufficientForGenuineManagedPublication() throws Exception {
        prepareCreator();
        approve(pendingDecisionPath(), auth(user(UserRole.ADMIN)));
        UUID id = publishedDraft();
        mvc.perform(get(DISCOVERY).header("Authorization", creatorBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(id.toString()));
        mvc.perform(get(DISCOVERY + "/" + id).header("Authorization", creatorBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Campaign retrieved"))
                .andExpect(jsonPath("$.data.id").value(id.toString()));
    }
}
