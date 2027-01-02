package com.creatorcommerce.platform.campaign.controller;

import com.creatorcommerce.platform.campaign.service.NegotiationQueryService;
import com.creatorcommerce.platform.campaign.service.NegotiationService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/creator")
@PreAuthorize("hasRole('CREATOR')")
public class CreatorNegotiationController extends NegotiationEndpoints {
    public CreatorNegotiationController(NegotiationService writes, NegotiationQueryService reads) {
        super(false,writes,reads);
    }
}
