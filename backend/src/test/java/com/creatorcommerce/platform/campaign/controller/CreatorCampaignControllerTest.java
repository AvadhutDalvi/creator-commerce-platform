package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest;
import com.creatorcommerce.platform.campaign.service.CampaignDiscoveryService;
import com.creatorcommerce.platform.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CreatorCampaignControllerTest {
    private static final String ROOT = "/api/creator/campaigns";
    private final CampaignDiscoveryService service = mock(CampaignDiscoveryService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorCampaignController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void defaultsAndInclusiveOffset() throws Exception {
        mvc.perform(get(ROOT)).andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Campaigns retrieved"));
        verify(service).list(new CampaignDiscoveryRequest(0, 20, null, null));
        mvc.perform(get(ROOT).param("page", "00200").param("size", "050")).andExpect(status().isOk());
        verify(service).list(new CampaignDiscoveryRequest(200, 50, null, null));
        mvc.perform(get(ROOT).param("page", "10000").param("size", "1")).andExpect(status().isOk());
        verify(service).list(new CampaignDiscoveryRequest(10000, 1, null, null));
    }

    @Test
    void rejectsInvalidNumbersAndOverflowBeforeService() throws Exception {
        for (String name : List.of("page", "size")) {
            for (String value : List.of("", " ", "1 ", " 1", "-1", "+1", "1e0", "1.0", "١", "2147483648", "9".repeat(100))) {
                invalid(name, value);
            }
        }
        invalid("size", "0");
        invalid("size", "51");
        for (String[] pair : List.of(new String[]{"10001","1"}, new String[]{"201","50"},
                new String[]{"1073741824","4"})) {
            mvc.perform(get(ROOT).param("page", pair[0]).param("size", pair[1])).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void strictNamesAndIds() throws Exception {
        for (String key : List.of("page", "size", "search", "categoryId")) {
            String value = key.equals("categoryId") ? UUID.randomUUID().toString() : "1";
            mvc.perform(get(ROOT).param(key, value, value)).andExpect(status().isBadRequest());
            mvc.perform(get(ROOT + "/" + UUID.randomUUID()).param(key, value)).andExpect(status().isBadRequest());
        }
        invalid("sort", "title");
        invalid("categoryId", "");
        invalid("categoryId", " ");
        invalid("categoryId", "1-1-1-1-1");
        mvc.perform(get(ROOT + "/bad")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void searchUnicodeAndControls() throws Exception {
        String symbol = Character.toString(0x1F680);
        for (String bad : List.of("\0", "\ud800", "\udc00", "x\ty", "x\u0085y", "x\u007fy", symbol.repeat(201))) {
            invalid("search", bad);
        }
        verifyNoInteractions(service);
        UUID id = UUID.randomUUID();
        mvc.perform(get(ROOT).param("search", "\u0085" + symbol.repeat(200) + "\u00a0")
                .param("categoryId", id.toString().toUpperCase(java.util.Locale.ROOT))).andExpect(status().isOk());
        verify(service).list(new CampaignDiscoveryRequest(0, 20, id, symbol.repeat(200)));
        mvc.perform(get(ROOT).param("search", "\u2007\t")).andExpect(status().isOk());
        verify(service).list(new CampaignDiscoveryRequest(0, 20, null, null));
    }

    private void invalid(String key, String value) throws Exception {
        mvc.perform(get(ROOT).param(key, value)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}
