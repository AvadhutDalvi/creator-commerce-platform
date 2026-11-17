
package com.creatorcommerce.platform.identity.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BusinessAccountRegistrationRequest(

        @NotBlank(message = "Full name is required")
        @Size(max = 150, message = "Full name cannot exceed 150 characters")
        String fullName,

        @NotBlank(message = "Email is required")
        @Email(message = "Please provide a valid email address")
        @Size(max = 320, message = "Email cannot exceed 320 characters")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
        String password,

        @NotBlank(message = "Business name is required")
        @Size(max = 200, message = "Business name cannot exceed 200 characters")
        String businessName,

        @Size(max = 2000, message = "Description cannot exceed 2000 characters")
        String description,

        @Size(max = 500, message = "Website URL cannot exceed 500 characters")
        String websiteUrl,

        @Size(max = 100, message = "Industry cannot exceed 100 characters")
        String industry,

        @Size(max = 255, message = "Location cannot exceed 255 characters")
        String location

) {
}
