package com.creatorcommerce.platform.social.service;

/** Safe callback outcome that requires the creator to take another action. */
public final class SocialOAuthActionRequiredException extends RuntimeException {

    public SocialOAuthActionRequiredException(String safeMessage) {
        super(safeMessage);
    }
}
