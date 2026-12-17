package com.creatorcommerce.platform.businessverification.service;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DocumentUploadRequestTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID profile = UUID.randomUUID();
    private final UUID application = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final DocumentUploadRequest request = new DocumentUploadRequest(application, "GST_CERTIFICATE", key, null);

    @Test
    void fingerprintBindsIdentityEvidenceAndReplacementIntent() {
        String digest = "a".repeat(64);
        String hash = request.fingerprint(owner, profile, "proof.pdf", 100, digest);
        assertTrue(hash.matches("[0-9a-f]{64}"));
        assertEquals(hash, request.fingerprint(owner, profile, "proof.pdf", 100, digest));
        assertNotEquals(hash, request.fingerprint(UUID.randomUUID(), profile, "proof.pdf", 100, digest));
        assertNotEquals(hash, request.fingerprint(owner, UUID.randomUUID(), "proof.pdf", 100, digest));
        assertNotEquals(hash, request.fingerprint(owner, profile, "other.pdf", 100, digest));
        assertNotEquals(hash, request.fingerprint(owner, profile, "proof.pdf", 101, digest));
        assertNotEquals(hash, request.fingerprint(owner, profile, "proof.pdf", 100, "b".repeat(64)));
        var replacement = new DocumentUploadRequest(application, request.type(), key, UUID.randomUUID());
        assertNotEquals(hash, replacement.fingerprint(owner, profile, "proof.pdf", 100, digest));
    }

    @Test
    void requiresSupportedTypeApplicationAndKey() {
        assertThrows(IllegalArgumentException.class, () -> new DocumentUploadRequest(application, "OTHER", key, null));
        assertThrows(IllegalArgumentException.class, () -> new DocumentUploadRequest(null, request.type(), key, null));
        assertThrows(IllegalArgumentException.class, () -> new DocumentUploadRequest(application, request.type(), null, null));
    }
}
