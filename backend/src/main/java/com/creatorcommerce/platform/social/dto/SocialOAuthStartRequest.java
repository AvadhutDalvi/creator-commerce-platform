package com.creatorcommerce.platform.social.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record SocialOAuthStartRequest(

        @NotNull(message = "Category ID is required")
        UUID categoryId

) {}
