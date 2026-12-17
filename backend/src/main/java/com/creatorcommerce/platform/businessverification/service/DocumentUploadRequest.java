package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

record DocumentUploadRequest(UUID applicationId, String type, UUID key, UUID predecessor) {
    private static final Set<String> TYPES = Set.of("BUSINESS_CERTIFICATE", "GST_CERTIFICATE", "UDYAM_CERTIFICATE");

    DocumentUploadRequest {
        if (applicationId == null || key == null || type == null || !TYPES.contains(type)) {
            throw new IllegalArgumentException("Application, supported certificate type and idempotency key required");
        }
    }

    String fingerprint(UUID owner, UUID profile, ValidatedPdf pdf) {
        return fingerprint(owner, profile, pdf.fileName(), pdf.sizeBytes(), pdf.sha256());
    }

    String fingerprint(UUID owner, UUID profile, String name, long size, String sha256) {
        // Fixed UUIDs and type, and a sanitized filename that cannot contain NUL.
        String input = String.join("\0", "pdf-v1", owner.toString(), profile.toString(), applicationId.toString(),
                type, predecessor == null ? "initial" : predecessor.toString(), name, Long.toString(size), sha256);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
