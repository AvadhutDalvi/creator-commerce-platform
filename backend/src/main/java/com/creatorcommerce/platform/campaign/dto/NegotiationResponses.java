package com.creatorcommerce.platform.campaign.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.Item;

public final class NegotiationResponses {
    private NegotiationResponses() {}
    public record Offer(UUID id, int versionNumber, UUID parentOfferId, String authorRole, Long amountMinor,
                        String currency, List<Item> deliverables, Integer revisionLimit, String note,
                        String state, OffsetDateTime createdAt, OffsetDateTime expiresAt) {}
    public record Detail(UUID id, UUID applicationId, UUID campaignId, String status, String applicationStatus,
                         Offer currentOffer, OffsetDateTime confirmedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
    public record Summary(UUID id, UUID applicationId, UUID campaignId, String status, String applicationStatus,
                          UUID currentOfferId, Integer currentVersionNumber, String currentOfferState,
                          OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime confirmedAt) {}
    public record Page<T>(List<T> items, int page, int size, long totalElements, long totalPages) {
        public Page { items = List.copyOf(items); }
    }
}
