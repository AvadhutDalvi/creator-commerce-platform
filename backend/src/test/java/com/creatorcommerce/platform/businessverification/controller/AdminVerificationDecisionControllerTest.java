package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.service.DecisionFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AdminVerificationDecisionControllerTest extends DecisionFixture {
    @Test
    void postOnlyAndCreatedEnvelope() throws Exception {
        mvc.perform(get(url()).header("Authorization", auth(admin))).andExpect(status().isMethodNotAllowed());
        decide(admin, REJECT).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.decisionId").isNotEmpty())
                .andExpect(jsonPath("$.data.applicationId").value(app.toString()))
                .andExpect(jsonPath("$.data.submissionId").value(submission.toString()))
                .andExpect(jsonPath("$.data.submissionNumber").value(1))
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.decision").value("REJECTED"))
                .andExpect(jsonPath("$.data.remarks").value("Please replace GST"))
                .andExpect(jsonPath("$.data.reviewedAt").isNotEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "null", "{}", "[]", "{\"decision\":0}", "{\"decision\":\"OTHER\"}",
            "{\"decision\":\"NEEDS_CHANGES\"}", "{\"decision\":\"REJECTED\"}",
            "{\"decision\":\"REJECTED\",\"remarks\":\"  \"}", "{\"decision\":\"REJECTED\",\"remarks\":42}",
            "{\"decision\":\"APPROVED\",\"reviewedAt\":null}", "{\"decision\":\"APPROVED\",\"reviewerId\":null}"})
    void invalidInput(String body) throws Exception {
        decide(admin, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").isNotEmpty());
        assertCounts(0);
    }
}
