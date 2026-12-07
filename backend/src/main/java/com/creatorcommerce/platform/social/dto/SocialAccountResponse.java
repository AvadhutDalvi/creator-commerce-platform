package com.creatorcommerce.platform.social.dto;

import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;

import java.util.UUID;

/** Public, token-free metadata for a creator's connected social account. */
public record SocialAccountResponse(
        UUID profileId,
        SocialPlatform platform,
        String platformUsername,
        String profileUrl,
        Long followerCount,
        boolean verified,
        SocialConnectionStatus connectionStatus
) {
}
