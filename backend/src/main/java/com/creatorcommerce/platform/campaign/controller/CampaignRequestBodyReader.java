package com.creatorcommerce.platform.campaign.controller;

import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;

final class CampaignRequestBodyReader {
    private static final int MAX_BODY_BYTES = 65_536;

    private CampaignRequestBodyReader() {}

    // Read inside the authorized method. A single extra byte distinguishes an exact fit from overflow.
    static byte[] readBody(HttpServletRequest request) {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) throw new BodyTooLarge();
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) throw new BodyTooLarge();
            if (body.length == 0) throw new IllegalArgumentException("Invalid campaign request");
            return body;
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid campaign request");
        }
    }

    static final class BodyTooLarge extends RuntimeException {}
}
