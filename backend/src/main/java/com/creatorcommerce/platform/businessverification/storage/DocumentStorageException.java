package com.creatorcommerce.platform.businessverification.storage;

/** Do not retain upstream exceptions. They can contain credentials, request URLs and payloads. */
public final class DocumentStorageException extends RuntimeException {
    public enum Reason { UNAVAILABLE, TIMEOUT, INVALID_METADATA, INTEGRITY_FAILURE, CONFLICT, REJECTED }

    private final Reason reason;

    public DocumentStorageException(Reason reason) {
        super("Private document storage request failed");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
