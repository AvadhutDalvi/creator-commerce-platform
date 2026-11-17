
package com.creatorcommerce.platform.identity.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreatorRegistrationRequest(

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

        @NotBlank(message = "Username is required")
        @Size(max = 60, message = "Username cannot exceed 60 characters")
        String username,

        @Size(max = 2000, message = "Bio cannot exceed 2000 characters")
        String bio,

        @Size(max = 500, message = "Profile image URL cannot exceed 500 characters")
        String profileImageUrl,

        @Size(max = 255, message = "Location cannot exceed 255 characters")
        String location,

        @Size(max = 100, message = "Category cannot exceed 100 characters")
        String primaryCategory

) {
}
