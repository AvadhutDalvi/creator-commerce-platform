package com.creatorcommerce.platform.identity.dto;

import com.creatorcommerce.platform.identity.entity.UserRole;

import java.util.UUID;

public record AuthResponse(
        UUID userId,
        String fullName,
        String email,
        UserRole role,
        String accessToken,
        String tokenType
) {
}