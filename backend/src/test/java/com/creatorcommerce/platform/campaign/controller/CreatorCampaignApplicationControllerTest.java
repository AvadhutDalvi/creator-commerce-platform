package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.service.*;
import com.creatorcommerce.platform.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CreatorCampaignApplicationControllerTest {
    private final CampaignApplicationSubmissionService writes = mock(CampaignApplicationSubmissionService.class);
    private final CampaignApplicationQueryService reads = mock(CampaignApplicationQueryService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorCampaignApplicationController(reads, writes))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final UUID campaign = UUID.randomUUID();
    private final String path = "/api/creator/campaigns/" + campaign + "/applications";

    private void accepted(String body, String normalized) throws Exception {
        var input = new CreateCampaignApplicationRequest(normalized);
        var created = new CampaignApplicationResponses.Created(UUID.randomUUID(), campaign, "PENDING",
                normalized, java.time.OffsetDateTime.now());
        when(writes.submit(campaign, input)).thenReturn(created);
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(header().string("Location", "/api/creator/applications/" + created.id()))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0"))
                .andExpect(jsonPath("$.message").value("Campaign application submitted"))
                .andExpect(jsonPath("$.data.id").value(created.id().toString()));
    }

    @Test
    void absentAndNormalized() throws Exception {
        for (String body : List.of("{}", "{\"message\":null}", "{\"message\":\"\"}", "{\"message\":\"\\t\\u0085 \"}")) {
            accepted(body, null);
        }
        accepted("{\"message\":\"\\u00a0 A  B\\r\\nC\\rD\\tE\\u3000\"}", "A  B\nC\nD\tE");
        String limit = "🚀".repeat(1000);
        accepted("{\"message\":\" " + limit + " \"}", limit);
    }

    @Test
    void invalidRepresentationsNeverReachWrites() throws Exception {
        for (String value : List.of("0", "false", "[]", "{}", "\"\\uD800\"", "\"\\uDC00\"", "\"\\u0000\"",
                "\"a\\u0085b\"", "\"a\\u001fb\"", "\"a\\u007fb\"", "\"" + "🚀".repeat(1001) + "\"")) {
            invalid("{\"message\":" + value + "}");
        }
        for (String key : List.of("id", "userId", "campaignId", "creatorProfileId", "businessProfileId", "status",
                "currency", "proposedAmountMinor", "appliedAt", "updatedAt", "other")) invalid("{\"" + key + "\":null}");
        for (String body : List.of("", " ", "{", "null", "1", "[]", "\"a\"", "{}{}", "{\"message\":null,\"message\":null}")) {
            invalid(body);
        }
        mvc.perform(post(path).contentType("text/plain").content("{}")).andExpect(status().isUnsupportedMediaType());
        mvc.perform(post(path + "?page=1").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/creator/applications/invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/creator/applications/" + campaign + "?sort=id")).andExpect(status().isBadRequest());
        verifyNoInteractions(writes, reads);
    }

    private void invalid(String body) throws Exception {
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid campaign application request"));
    }

    @Test
    void pageTotalsStayLong() {
        var page = new CampaignApplicationResponses.Page<>(List.of(), new CampaignApplicationPageRequest(0, 2), Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE / 2 + 1, page.totalPages());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "c181",     // overlong A
            "e08181",   // overlong A in three bytes
            "c328",     // invalid continuation
            "e282",     // truncated before the closing quote
            "eda080",   // surrogate scalar
            "f4908080", // above U+10FFFF
            "80",       // lone continuation
            "ff"        // invalid lead
    })
    void rejectsMalformedUtf8InMessage(String hex) throws Exception {
        // Identical JSON framing for each input. Only the message bytes vary.
        invalidBytes(HexFormat.of().parseHex("7b226d657373616765223a22" + hex + "227d"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7b007d00", "007b007d",                 // UTF-16 LE/BE {}
            "7b0000007d000000", "0000007b0000007d", // UTF-32 LE/BE {}
            "fffe7b007d00", "feff007b007d",         // UTF-16 BOM
            "7b226dc1a57373616765223a6e756c6c7d",   // overlong e in the property name
            "7b7de282"                              // incomplete sequence at EOF
    })
    void rejectsNonUtf8Representations(String hex) throws Exception {
        invalidBytes(HexFormat.of().parseHex(hex));
    }

    private void invalidBytes(byte[] body) throws Exception {
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid campaign application request"))
                .andExpect(jsonPath("$.data").isEmpty());
        verifyNoInteractions(writes, reads);
    }

    @Test
    void validUtf8BytesAndBomPreserveMessage() throws Exception {
        for (String message : List.of("A", "é界🚀", "🚀".repeat(1000))) {
            var expected = new CreateCampaignApplicationRequest(message);
            var created = new CampaignApplicationResponses.Created(UUID.randomUUID(), campaign, "PENDING",
                    message, java.time.OffsetDateTime.now());
            when(writes.submit(campaign, expected)).thenReturn(created);
            for (String prefix : List.of("", "\uFEFF")) {
                byte[] body = (prefix + "{\"message\":\"" + message + "\"}").getBytes(UTF_8);
                mvc.perform(post(path).contentType("application/json").content(body))
                        .andExpect(status().isCreated()).andExpect(jsonPath("$.data.message").value(message));
            }
            verify(writes, times(2)).submit(campaign, expected);
        }
    }
}
