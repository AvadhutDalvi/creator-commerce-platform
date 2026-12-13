package com.creatorcommerce.platform.businessverification.exception;

/**
 * Thrown when a business verification operation requires an ACTIVE checklist version
 * and none is currently configured.
 */
public class ActiveChecklistNotConfiguredException extends RuntimeException {

    public ActiveChecklistNotConfiguredException(String message) {
        super(message);
    }
}
