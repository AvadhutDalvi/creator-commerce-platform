
package com.creatorcommerce.platform.creator.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;
import java.util.UUID;

public record CreatorProfileRequest(

        @NotBlank(message = "Username is required")
        @Size(min = 3, max = 60,
                message = "Username must be between 3 and 60 characters")
        @Pattern(
                regexp = "^\\s*[a-zA-Z0-9._]+\\s*$",
                message = "Username can contain only letters, numbers, underscores and periods"
        )
        String username,

        @Size(max = 1000, message = "Bio cannot exceed 1000 characters")
        String bio,

        @Pattern(
                regexp = "(?i)^https?://\\S+$",
                message = "Profile image URL must start with http:// or https:// and contain no spaces"
        )
        String profileImageUrl,

        @Size(max = 255, message = "Location cannot exceed 255 characters")
        String location,

        @Size(max = 5, message = "You can select a maximum of 5 categories")
        Set<UUID> categoryIds

) {}
