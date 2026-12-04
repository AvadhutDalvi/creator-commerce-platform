package com.creatorcommerce.platform.social.dto;

import com.creatorcommerce.platform.social.enums.SocialPlatform;

import java.util.UUID;

public record SocialOAuthCallbackContext(
        UUID userId,
        UUID categoryId,
        SocialPlatform platform,
        String codeVerifier,
        String stateHash
) {
}
