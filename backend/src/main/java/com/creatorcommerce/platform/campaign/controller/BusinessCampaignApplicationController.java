package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest;
import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.*;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignApplicationRequest;
import com.creatorcommerce.platform.campaign.service.CampaignApplicationQueryService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest.id;

@RestController
@RequestMapping("/api/business/campaigns/{campaignId}/applications")
@PreAuthorize("hasRole('BUSINESS_OWNER')")
public class BusinessCampaignApplicationController {
    private static final String CACHE = "private, no-store, max-age=0";
    private final CampaignApplicationQueryService queries;

    public BusinessCampaignApplicationController(CampaignApplicationQueryService queries) {
        this.queries = queries;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Page<BusinessSummary>>> list(
            @PathVariable String campaignId, HttpServletRequest request) {
        var page = CampaignApplicationPageRequest.parse(request.getParameterMap());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(ApiResponse.success("Campaign applicants retrieved", queries.applicants(id(campaignId), page)));
    }

    @GetMapping("/{applicationId}")
    public ResponseEntity<ApiResponse<BusinessDetail>> detail(
            @PathVariable String campaignId, @PathVariable String applicationId, HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw CreateCampaignApplicationRequest.invalid();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(ApiResponse.success("Campaign applicant retrieved", queries.applicant(id(campaignId), id(applicationId))));
    }
}
