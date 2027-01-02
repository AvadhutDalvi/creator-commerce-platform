package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests;
import com.creatorcommerce.platform.campaign.dto.NegotiationResponses.*;
import com.creatorcommerce.platform.campaign.service.NegotiationQueryService;
import com.creatorcommerce.platform.campaign.service.NegotiationService;
import com.creatorcommerce.platform.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import static com.creatorcommerce.platform.campaign.dto.NegotiationRequests.*;

@RestController
@RequestMapping("/api/business")
@PreAuthorize("hasRole('BUSINESS_OWNER')")
public class BusinessNegotiationController extends NegotiationEndpoints {
    public BusinessNegotiationController(NegotiationService writes, NegotiationQueryService reads) {
        super(true,writes,reads);
    }

    @PostMapping(value="/campaigns/{campaignId}/applications/{applicationId}/negotiations",consumes="application/json")
    public ResponseEntity<ApiResponse<Detail>> initiate(@PathVariable String campaignId,
            @PathVariable String applicationId, HttpServletRequest request) {
        var result=writes.initiate(id(campaignId),id(applicationId),proposal(body(request),false));
        return ResponseEntity.created(URI.create("/api/business/negotiations/"+result.id()))
                .header(HttpHeaders.CACHE_CONTROL,CACHE).body(ApiResponse.success("Negotiation initiated",result));
    }
}

// Shared participant routes inherit the concrete controller's authority and URL prefix.
abstract class NegotiationEndpoints {
    static final String CACHE="private, no-store, max-age=0";
    private final boolean business;
    final NegotiationService writes;
    private final NegotiationQueryService reads;

    NegotiationEndpoints(boolean business, NegotiationService writes, NegotiationQueryService reads) {
        this.business=business;
        this.writes=writes;
        this.reads=reads;
    }

    static byte[] body(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw invalid();
        try { return CampaignRequestBodyReader.readBody(request); }
        catch (IllegalArgumentException ex) { throw NegotiationRequests.invalid(); }
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(String message,T data) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,CACHE).body(ApiResponse.success(message,data));
    }

    @GetMapping("/negotiations")
    public ResponseEntity<ApiResponse<Page<Summary>>> list(HttpServletRequest request) {
        return ok("Negotiations retrieved",reads.list(business,window(request.getParameterMap(),false)));
    }

    @GetMapping("/negotiations/{negotiationId}")
    public ResponseEntity<ApiResponse<Detail>> get(@PathVariable String negotiationId,HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) throw invalid();
        return ok("Negotiation retrieved",reads.get(business,id(negotiationId)));
    }

    @GetMapping("/negotiations/{negotiationId}/offers")
    public ResponseEntity<ApiResponse<Page<Offer>>> history(@PathVariable String negotiationId,HttpServletRequest request) {
        return ok("Offers retrieved",reads.history(business,id(negotiationId),window(request.getParameterMap(),true)));
    }

    @PostMapping(value="/negotiations/{negotiationId}/offers",consumes="application/json")
    public ResponseEntity<ApiResponse<Offer>> counter(@PathVariable String negotiationId,HttpServletRequest request) {
        var result=writes.counter(business,id(negotiationId),proposal(body(request),true));
        return ResponseEntity.status(HttpStatus.CREATED).header(HttpHeaders.CACHE_CONTROL,CACHE)
                .body(ApiResponse.success("Offer created",result));
    }

    @PostMapping(value="/negotiations/{negotiationId}/accept",consumes="application/json")
    public ResponseEntity<ApiResponse<Detail>> accept(@PathVariable String negotiationId,HttpServletRequest request) {
        return ok("Collaboration confirmed",writes.accept(business,id(negotiationId),action(body(request))));
    }

    @PostMapping(value="/negotiations/{negotiationId}/decline",consumes="application/json")
    public ResponseEntity<ApiResponse<Detail>> decline(@PathVariable String negotiationId,HttpServletRequest request) {
        return ok("Negotiation declined",writes.decline(business,id(negotiationId),action(body(request))));
    }

    @ExceptionHandler(CampaignRequestBodyReader.BodyTooLarge.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public ApiResponse<Void> oversized() { return ApiResponse.error("Campaign request exceeds 65536 bytes"); }
}
