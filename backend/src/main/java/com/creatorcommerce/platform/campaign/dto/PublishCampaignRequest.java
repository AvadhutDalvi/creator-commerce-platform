package com.creatorcommerce.platform.campaign.dto;

public record PublishCampaignRequest(long version) {
    public PublishCampaignRequest {
        if (version < 0) throw new IllegalArgumentException("Invalid campaign version");
    }

    public static PublishCampaignRequest parse(byte[] body) {
        var object = CreateCampaignDraftRequest.object(body, 1);
        return new PublishCampaignRequest(CreateCampaignDraftRequest.integer(object.path("version")));
    }
}
