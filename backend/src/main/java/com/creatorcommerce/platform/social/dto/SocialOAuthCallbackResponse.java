package com.creatorcommerce.platform.social.dto;

import com.creatorcommerce.platform.social.entity.CreatorPlatformProfile;
import com.creatorcommerce.platform.social.enums.SocialConnectionStatus;
import com.creatorcommerce.platform.social.enums.SocialPlatform;

public record SocialOAuthCallbackResponse(
        SocialPlatform platform,
        String platformUsername,
        String profileUrl,
        Long followerCount,
        boolean verified,
        SocialConnectionStatus connectionStatus
) {

    public static SocialOAuthCallbackResponse from(
            CreatorPlatformProfile profile
    ) {
        return new SocialOAuthCallbackResponse(
                profile.getPlatform(),
                profile.getPlatformUsername(),
                profile.getProfileUrl(),
                profile.getFollowerCount(),
                profile.isVerified(),
                profile.getConnectionStatus()
        );
    }
}