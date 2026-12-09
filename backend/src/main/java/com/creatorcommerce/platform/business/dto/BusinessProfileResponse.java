
package com.creatorcommerce.platform.business.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record BusinessProfileResponse(

        UUID id,
        String businessName,
        String description,
        String websiteUrl,
        String logoUrl,
        String industry,
        String location,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt

) {}
