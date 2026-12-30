package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.service.*;
import com.creatorcommerce.platform.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BusinessCampaignApplicationControllerTest {
    private final CampaignApplicationQueryService queries = mock(CampaignApplicationQueryService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new BusinessCampaignApplicationController(queries),
                    new CreatorCampaignApplicationController(queries, mock(CampaignApplicationSubmissionService.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final UUID campaign = UUID.randomUUID();
    private final String path = "/api/business/campaigns/" + campaign + "/applications";

    @Test
    void inclusiveLimitsAndDefaults() throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Campaign applicants retrieved"));
        verify(queries).applicants(campaign, new CampaignApplicationPageRequest(0, 20));
        mvc.perform(get(path + "?page=00200&size=050")).andExpect(status().isOk());
        verify(queries).applicants(campaign, new CampaignApplicationPageRequest(200, 50));
        mvc.perform(get("/api/creator/applications?page=10000&size=1")).andExpect(status().isOk());
        verify(queries).applications(new CampaignApplicationPageRequest(10000, 1));
    }

    @Test
    void invalidPaginationAndAssociationPaths() throws Exception {
        for (String root : List.of(path, "/api/creator/applications")) {
            for (String key : List.of("page", "size")) {
                for (String val : List.of("", " ", "-1", "+1", "1.0", "1e0", "١", "2147483648")) {
                    mvc.perform(get(root).param(key, val)).andExpect(status().isBadRequest());
                }
                mvc.perform(get(root).param(key, "1", "1")).andExpect(status().isBadRequest());
            }
            for (String query : List.of("categoryId=x", "search=", "sort=id", "status=PENDING", "size=0", "size=51",
                    "page=10001&size=1", "page=1073741824&size=4")) {
                mvc.perform(get(root + "?" + query)).andExpect(status().isBadRequest());
            }
        }
        mvc.perform(get(path + "/" + campaign + "?size=1")).andExpect(status().isBadRequest());
        mvc.perform(get(path + "/bad")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/business/campaigns/bad/applications")).andExpect(status().isBadRequest());
        verifyNoInteractions(queries);
    }
}
