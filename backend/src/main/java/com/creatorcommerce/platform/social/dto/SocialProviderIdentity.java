package com.creatorcommerce.platform.social.dto;

public record SocialProviderIdentity(
        String providerAccountId,
        String username,
        String profileUrl,
        Long followerCount,
        boolean providerVerified
) {
}
