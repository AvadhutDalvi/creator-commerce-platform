package com.creatorcommerce.platform.social.service;

/** Safe identity-provider failure classification without a provider response body or cause. */
public final class SocialProviderIdentityException extends RuntimeException {

    public enum Kind {
        INVALID_CREDENTIALS,
        TRANSIENT,
        CONFIGURATION,
        INVALID_RESPONSE
    }

    private final Kind kind;

    public SocialProviderIdentityException(Kind kind, String safeMessage) {
        super(safeMessage);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
