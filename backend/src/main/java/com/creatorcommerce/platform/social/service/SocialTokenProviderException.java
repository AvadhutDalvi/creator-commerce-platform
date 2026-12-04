package com.creatorcommerce.platform.social.service;

/** Safe classification of provider token failures; never carries tokens or raw provider bodies. */
public final class SocialTokenProviderException extends RuntimeException {

    public enum Kind {
        INVALID_CREDENTIALS,
        TRANSIENT,
        CONFIGURATION,
        INVALID_RESPONSE
    }

    private final Kind kind;

    public SocialTokenProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
