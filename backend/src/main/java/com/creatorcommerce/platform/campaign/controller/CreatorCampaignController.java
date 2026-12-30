package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.service.CampaignDiscoveryService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/creator/campaigns")
@PreAuthorize("hasRole('CREATOR')")
public class CreatorCampaignController {
    private final CampaignDiscoveryService discovery;

    public CreatorCampaignController(CampaignDiscoveryService discovery) {
        this.discovery = discovery;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<CreatorCampaignPageResponse>> list(HttpServletRequest request) {
        var filters = CampaignDiscoveryRequest.parse(request.getParameterMap());
        return success("Campaigns retrieved", discovery.list(filters));
    }

    @GetMapping("/{campaignId}")
    public ResponseEntity<ApiResponse<CreatorCampaignDetailResponse>> detail(
            @PathVariable String campaignId, HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) {
            throw new IllegalArgumentException("Campaign detail does not accept query parameters");
        }
        return success("Campaign retrieved", discovery.detail(CreateCampaignDraftRequest.uuid(campaignId)));
    }

    private static <T> ResponseEntity<ApiResponse<T>> success(String message, T data) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0")
                .body(ApiResponse.success(message, data));
    }
}
