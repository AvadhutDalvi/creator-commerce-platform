package com.creatorcommerce.platform.campaign.dto;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.creatorcommerce.platform.campaign.dto.CreateCampaignApplicationRequest.invalid;

public record CampaignApplicationPageRequest(int page, int size) {
    public CampaignApplicationPageRequest {
        if (page < 0 || size < 1 || size > 50 || (long) page * size > 10_000) throw invalid();
    }

    public long offset() {
        return (long) page * size;
    }

    public static CampaignApplicationPageRequest parse(Map<String, String[]> params) {
        if (!Set.of("page", "size").containsAll(params.keySet())) throw invalid();
        try {
            var parsed = CampaignDiscoveryRequest.parse(params);
            return new CampaignApplicationPageRequest(parsed.page(), parsed.size());
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    public static UUID id(String value) {
        try {
            return CreateCampaignDraftRequest.uuid(value);
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }
}
