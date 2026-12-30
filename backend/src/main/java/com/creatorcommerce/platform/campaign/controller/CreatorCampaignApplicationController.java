package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest;
import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.*;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignApplicationRequest;
import com.creatorcommerce.platform.campaign.service.CampaignApplicationQueryService;
import com.creatorcommerce.platform.campaign.service.CampaignApplicationSubmissionService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

import static com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest.id;

@RestController
@RequestMapping("/api/creator")
@PreAuthorize("hasRole('CREATOR')")
public class CreatorCampaignApplicationController {
    private static final String CACHE = "private, no-store, max-age=0";
    private final CampaignApplicationQueryService queries;
    private final CampaignApplicationSubmissionService submissions;

    public CreatorCampaignApplicationController(CampaignApplicationQueryService queries,
                                                CampaignApplicationSubmissionService submissions) {
        this.queries = queries;
        this.submissions = submissions;
    }

    @PostMapping(value = "/campaigns/{campaignId}/applications", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Created>> submit(@PathVariable String campaignId, HttpServletRequest request) {
        var campaign = id(campaignId);
        if (!request.getParameterMap().isEmpty()) throw CreateCampaignApplicationRequest.invalid();
        CreateCampaignApplicationRequest body;
        try {
            body = CreateCampaignApplicationRequest.parse(CampaignRequestBodyReader.readBody(request));
        } catch (IllegalArgumentException ex) {
            throw CreateCampaignApplicationRequest.invalid();
        }
        var result = submissions.submit(campaign, body);
        return ResponseEntity.created(URI.create("/api/creator/applications/" + result.id()))
                .header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(ApiResponse.success("Campaign application submitted", result));
    }

    @ExceptionHandler(CampaignRequestBodyReader.BodyTooLarge.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public ApiResponse<Void> oversized() {
        return ApiResponse.error("Campaign request exceeds 65536 bytes");
    }

    @GetMapping("/applications")
    public ResponseEntity<ApiResponse<Page<CreatorSummary>>> list(HttpServletRequest request) {
        var page = CampaignApplicationPageRequest.parse(request.getParameterMap());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(ApiResponse.success("Campaign applications retrieved", queries.applications(page)));
    }

    @GetMapping("/applications/{applicationId}")
    public ResponseEntity<ApiResponse<CreatorDetail>> detail(
            @PathVariable String applicationId, HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw CreateCampaignApplicationRequest.invalid();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(ApiResponse.success("Campaign application retrieved", queries.application(id(applicationId))));
    }
}
