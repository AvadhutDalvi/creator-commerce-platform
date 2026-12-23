package com.creatorcommerce.platform.businessverification.security;

import com.creatorcommerce.platform.businessverification.service.DecisionFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminVerificationDecisionSecurityIntegrationTest extends DecisionFixture {
    @ParameterizedTest
    @ValueSource(strings = {"anonymous","invalid","creator","owner","inactive","demoted","deleted"})
    void persistedAuthorization(String scenario) throws Exception {
        String bearer = auth(admin);
        int expected = 403;
        switch (scenario) {
            case "anonymous" -> { bearer = null; expected = 401; }
            case "invalid" -> { bearer = "Bearer invalid"; expected = 401; }
            case "creator" -> bearer = auth(user(UserRole.CREATOR));
            case "owner" -> bearer = auth(owner);
            case "inactive" -> db.update("UPDATE users SET is_active=false WHERE id=?", admin.getId());
            case "demoted" -> db.update("UPDATE users SET role='CREATOR' WHERE id=?", admin.getId());
            case "deleted" -> users.deleteById(admin.getId());
        }
        var request = post(url()).contentType("application/json").content(APPROVE);
        if (bearer != null) request.header("Authorization", bearer);
        mvc.perform(request).andExpect(status().is(expected));
        assertCounts(0);
    }

    @Test
    void mismatchedSubmissionAndCreatorApplication() throws Exception {
        UUID other = submission;
        prepare();
        UUID current = submission;
        submission = other;
        decide(admin, APPROVE).andExpect(status().isNotFound());
        submission = current;
        app = db.queryForObject("""
                INSERT INTO verification_applications(user_id,account_type,status,submitted_at)
                VALUES (?,'CREATOR','PENDING',now()) RETURNING id
                """, UUID.class, user(UserRole.CREATOR).getId());
        decide(admin, APPROVE).andExpect(status().isNotFound());
        assertCounts(0);
    }

    @Test
    void noAuthorityInjectionOrCrossOwnerLeak() throws Exception {
        var other = owner;
        prepare();
        decide(admin, "{\"decision\":\"APPROVED\",\"reviewedByUserId\":\"" + other.getId() + "\"}")
                .andExpect(status().isBadRequest());
        var response = decide(admin, REJECT).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        for (String field : new String[]{"private_", "asset_", "CLOUDINARY", "objectKey", "provider", "audit",
                "reviewer", admin.getId().toString()}) assertFalse(response.contains(field));
        for (String route : new String[]{"/current", "/applications"}) {
            String body = mvc.perform(get(OWNER + route).header("Authorization", auth(other)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertFalse(body.contains("Please replace GST"));
            assertFalse(body.contains(submission.toString()));
        }
    }
}
