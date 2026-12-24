package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.service.CampaignDraftService;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationService;
import com.creatorcommerce.platform.campaign.dto.PublishCampaignRequest;
import com.creatorcommerce.platform.campaign.service.CampaignQueryService;
import com.creatorcommerce.platform.common.exception.GlobalExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.mock.web.DelegatingServletInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BusinessCampaignControllerTest {
    private final CampaignDraftService writes = mock(CampaignDraftService.class);
    private final CampaignPublicationService publications = mock(CampaignPublicationService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new BusinessCampaignController(writes, mock(CampaignQueryService.class), publications))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private static final String ROOT = "/api/business/campaigns";
    private static final String ITEM = ROOT + "/" + UUID.randomUUID();
    private static final String FORM = """
            {"title":"A","description":"B","budgetMinor":10,"maxCreators":2,"currency":"INR",
            "categoryId":"%s","startDate":"2000-02-29","endDate":"2000-02-29"}
            """.formatted(UUID.randomUUID()).strip();

    @ParameterizedTest
    @ValueSource(strings = {"1.0","2.5","1e0","\"1\"","9223372036854775808","-1","true","null","[]","{}"})
    void strictIntegers(String bad) throws Exception {
        reject(FORM.replace(":10,", ":" + bad + ","));
        reject(FORM.replace(":2,", ":" + bad + ","));
        mvc.perform(put(ITEM).contentType("application/json").content(FORM.replace("}", ",\"version\":" + bad + "}")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(writes);
    }

    @Test
    void malformedOrIncomplete() throws Exception {
        for (String input : List.of("null", "{}", "[]", FORM + " {}", FORM.replace("{", "{\"title\":\"X\","),
                FORM.replace("\"title\":\"A\",", ""), FORM.replace("title", "ownerId"),
                FORM.replace("2000-02-29", "2001-02-29"), FORM.replace("2000-02-29","2000-2-29"),
                FORM.replaceFirst("2000-02-29","2000-03-01"), FORM.replace("INR","inr"),
                FORM.replaceFirst("[a-f0-9-]{36}","1-1-1-1-1"), FORM.replace("\"A\"","1"),
                FORM.replace("\"B\"","null"))) reject(input);
        verifyNoInteractions(writes);
    }

    @Test
    void rejectsInvalidRepresentationsWithoutMutation() throws Exception {
        for (String input : List.of(FORM.replace("{", "{\"categoryId\":\"" + UUID.randomUUID() + "\","),
                FORM.replace("description", "unexpected"), FORM.replace("A", "\\u0000"),
                FORM.replace("\"A\"", "\"\\uD800\""), FORM.replace("\"B\"", "\"\\uDC00\""),
                FORM.replace(":10,", ":" + "9".repeat(2000) + ","),
                FORM.replace(":10,", ":1000000001,"), FORM.replace(":2,", ":4294967297,"))) {
            reject(input);
            mvc.perform(put(ITEM).contentType("application/json")
                    .content(input.replace("}", ",\"version\":0}"))).andExpect(status().isBadRequest());
        }
        mvc.perform(put(ITEM).contentType("application/json")
                .content(FORM.replace("}", ",\"version\":0,\"version\":1}"))).andExpect(status().isBadRequest());
        verifyNoInteractions(writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oversizedBodyNeverReachesDraftService(boolean creating) throws Exception {
        for (int size : List.of(65537, 1024 * 1024)) {
            mvc.perform((creating ? post(ROOT) : put(ITEM)).contentType("application/json").content(new byte[size]))
                    .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
        verifyNoInteractions(writes);
    }

    @Test
    void rejectsDeclaredOverflowBeforeReadingAndBoundsUnknownOrUnderstatedLength() throws Exception {
        var controller = new BusinessCampaignController(writes, mock(CampaignQueryService.class), publications);
        var request = mock(HttpServletRequest.class);
        when(request.getContentLengthLong()).thenReturn(65537L, -1L, 5L);
        var declared = assertThrows(RuntimeException.class, () -> controller.create(request));
        verify(request, never()).getInputStream();
        for (boolean creating : List.of(true, false)) {
            var bytes = new ByteArrayInputStream(new byte[100000]);
            when(request.getInputStream()).thenReturn(new DelegatingServletInputStream(bytes));
            assertThrows(declared.getClass(), () -> {
                if (creating) controller.create(request);
                else controller.update(UUID.randomUUID().toString(), request);
            });
            assertEquals(65537, 100000 - bytes.available());
        }
        verifyNoInteractions(writes);
    }

    @Test
    void strictPublicationBodyAndPath() throws Exception {
        for (String value : List.of("-1", "1.0", "2.5", "1e0", "\"0\"", "true", "null", "[]", "{}", "9223372036854775808")) {
            rejectPublication(ITEM, "{\"version\":" + value + "}");
        }
        for (String body : List.of("", "{", "null", "[]", "{}", "{\"owner\":0}", "{\"version\":0} {}",
                "{\"version\":0,\"version\":1}", "{\"version\":0,\"verified\":true}")) {
            rejectPublication(ITEM, body);
        }
        rejectPublication(ROOT + "/1-1-1-1-1", "{\"version\":0}");
        verifyNoInteractions(publications);
        mvc.perform(post(ITEM + "/publish").contentType("application/json").content("{\"version\":9223372036854775807}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Campaign published"));
        verify(publications).publish(UUID.fromString(ITEM.substring(ROOT.length() + 1)), new PublishCampaignRequest(Long.MAX_VALUE));
    }

    private void rejectPublication(String path, String body) throws Exception {
        mvc.perform(post(path + "/publish").contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void publicationBoundsBeforePathAndParsing() throws Exception {
        var controller = new BusinessCampaignController(writes, mock(CampaignQueryService.class), publications);
        var request = mock(HttpServletRequest.class);
        when(request.getContentLengthLong()).thenReturn(65537L, -1L, 5L);
        var overflow = assertThrows(RuntimeException.class, () -> controller.publish("bad", request));
        verify(request, never()).getInputStream();
        for (int i = 0; i < 2; i++) {
            var bytes = new ByteArrayInputStream(new byte[100000]);
            when(request.getInputStream()).thenReturn(new DelegatingServletInputStream(bytes));
            assertThrows(overflow.getClass(), () -> controller.publish("bad", request));
            assertEquals(65537, 100000 - bytes.available());
        }
        mvc.perform(post(ROOT + "/bad/publish").contentType("application/json").content(new byte[65537]))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(publications);
    }

    private void reject(String input) throws Exception {
        mvc.perform(post(ROOT).contentType("application/json").content(input))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void onlyOptimisticConflictIsTranslatedAndInternalDetailsStayPrivate() throws Exception {
        when(writes.update(any(), any())).thenThrow(new OptimisticLockingFailureException("internal detail"))
                .thenThrow(new DataIntegrityViolationException("internal detail"));
        for (int code : List.of(409, 500)) {
            var result = mvc.perform(put(ITEM).contentType("application/json")
                    .content(FORM.replace("}", ",\"version\":0}")))
                    .andExpect(status().is(code)).andReturn();
            assertFalse(result.getResponse().getContentAsString().contains("internal detail"));
        }
    }
}
