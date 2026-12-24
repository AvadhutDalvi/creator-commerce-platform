package com.creatorcommerce.platform.campaign.dto;

public record UpdateCampaignDraftRequest(CreateCampaignDraftRequest fields, long version) {
    public UpdateCampaignDraftRequest {
        if (fields == null || version < 0) throw new IllegalArgumentException("Invalid campaign update");
    }

    public static UpdateCampaignDraftRequest parse(byte[] body) {
        var object = CreateCampaignDraftRequest.object(body, 9);
        return new UpdateCampaignDraftRequest(CreateCampaignDraftRequest.fields(object),
                CreateCampaignDraftRequest.integer(object.path("version")));
    }
}
