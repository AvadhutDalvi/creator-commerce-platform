package com.creatorcommerce.platform.campaign.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class CampaignApplicationResponses {
    private CampaignApplicationResponses() {}

    public record Created(UUID id, UUID campaignId, String status, String message, OffsetDateTime appliedAt) {}

    public record CreatorSummary(UUID id, UUID campaignId, String campaignTitle, String businessName,
                                 String status, OffsetDateTime appliedAt) {}

    public record CreatorDetail(UUID id, UUID campaignId, String campaignTitle, String businessName,
                                String status, OffsetDateTime appliedAt, String message) {}

    public record Applicant(String username, String profileImageUrl) {}

    public record BusinessSummary(UUID id, UUID campaignId, Applicant creator, String status, OffsetDateTime appliedAt) {}

    public record BusinessDetail(UUID id, UUID campaignId, Applicant creator, String status,
                                 OffsetDateTime appliedAt, String message) {}

    public record Page<T>(List<T> items, int page, int size, long totalElements, long totalPages) {
        public Page {
            items = List.copyOf(items);
        }

        public Page(List<T> items, CampaignApplicationPageRequest request, long total) {
            this(items, request.page(), request.size(), total, Math.ceilDiv(total, request.size()));
        }
    }
}
