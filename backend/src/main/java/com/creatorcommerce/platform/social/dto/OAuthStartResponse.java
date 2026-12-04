package com.creatorcommerce.platform.social.dto;

import com.creatorcommerce.platform.social.enums.SocialPlatform;

import java.time.OffsetDateTime;

public record OAuthStartResponse(
        SocialPlatform platform,
        String authorizationUrl,
        String state,
        String codeChallenge,
        String codeChallengeMethod,
        OffsetDateTime expiresAt
) {
}