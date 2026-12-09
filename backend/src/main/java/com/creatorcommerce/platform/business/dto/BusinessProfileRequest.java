
package com.creatorcommerce.platform.business.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record BusinessProfileRequest(

        @NotBlank(message = "Business name is required")
        @Size(max = 200, message = "Business name cannot exceed 200 characters")
        String businessName,

        @Size(max = 2000, message = "Description cannot exceed 2000 characters")
        String description,

        @Pattern(
                regexp = "(?i)^(?:\\s*|https?://\\S+)$",
                message = "Website URL must start with http:// or https:// and contain no spaces"
        )
        String websiteUrl,

        @Pattern(
                regexp = "(?i)^(?:\\s*|https?://\\S+)$",
                message = "Logo URL must start with http:// or https:// and contain no spaces"
        )
        String logoUrl,

        @Size(max = 100, message = "Industry cannot exceed 100 characters")
        String industry,

        @Size(max = 255, message = "Location cannot exceed 255 characters")
        String location

) {}
