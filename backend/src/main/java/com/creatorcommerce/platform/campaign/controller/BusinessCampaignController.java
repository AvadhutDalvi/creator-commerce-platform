package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.*;
import com.creatorcommerce.platform.campaign.service.CampaignDraftService;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationService;
import com.creatorcommerce.platform.campaign.service.CampaignQueryService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static com.creatorcommerce.platform.campaign.controller.CampaignRequestBodyReader.readBody;

@RestController
@RequestMapping("/api/business/campaigns")
@PreAuthorize("hasRole('BUSINESS_OWNER')")
public class BusinessCampaignController {
    private final CampaignDraftService drafts;
    private final CampaignQueryService queries;
    private final CampaignPublicationService publications;

    public BusinessCampaignController(CampaignDraftService drafts, CampaignQueryService queries,
                                      CampaignPublicationService publications) {
        this.publications = publications;
        this.drafts = drafts;
        this.queries = queries;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CampaignResponse> create(HttpServletRequest request) {
        byte[] body = readBody(request);
        return ApiResponse.success("Campaign draft created", drafts.create(CreateCampaignDraftRequest.parse(body)));
    }

    @PutMapping(value = "/{campaignId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<CampaignResponse> update(@PathVariable String campaignId, HttpServletRequest request) {
        byte[] body = readBody(request);
        return ApiResponse.success("Campaign draft updated",
                drafts.update(CreateCampaignDraftRequest.uuid(campaignId), UpdateCampaignDraftRequest.parse(body)));
    }

    @PostMapping(value = "/{campaignId}/publish", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<CampaignResponse> publish(@PathVariable String campaignId, HttpServletRequest request) {
        byte[] body = readBody(request);
        return ApiResponse.success("Campaign published",
                publications.publish(CreateCampaignDraftRequest.uuid(campaignId), PublishCampaignRequest.parse(body)));
    }

    @GetMapping("/{campaignId}")
    public ApiResponse<CampaignResponse> detail(@PathVariable String campaignId) {
        return ApiResponse.success("Campaign retrieved", queries.detail(CreateCampaignDraftRequest.uuid(campaignId)));
    }

    @GetMapping
    public ApiResponse<CampaignPageResponse> list(@RequestParam(required = false) String page,
                                                  @RequestParam(required = false) String size) {
        return ApiResponse.success("Campaigns retrieved", queries.list(number(page, 0), number(size, 20)));
    }

    private static int number(String value, int fallback) {
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid campaign pagination");
        }
    }

    @ExceptionHandler(CampaignRequestBodyReader.BodyTooLarge.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public ApiResponse<Void> oversized() {
        return ApiResponse.error("Campaign request exceeds 65536 bytes");
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, OptimisticLockException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public ApiResponse<Void> conflict() {
        return ApiResponse.error("Stale campaign version");
    }
}
