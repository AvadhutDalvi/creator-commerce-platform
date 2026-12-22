package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import com.creatorcommerce.platform.businessverification.storage.StoredDocumentMetadata;
import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Standalone adapter fixture only. Never use for database-backed verification evidence. */
final class OwnedTestUpload implements AutoCloseable {
    private final DocumentStorageService storage;
    private final StoredDocumentMetadata receipt;

    private OwnedTestUpload(DocumentStorageService storage, StoredDocumentMetadata receipt) {
        this.storage = storage;
        this.receipt = receipt;
    }

    static OwnedTestUpload create(DocumentStorageService storage, ValidatedPdf pdf) {
        String key = "bv3test" + UUID.randomUUID().toString().replace("-", "");
        assertTrue(storage.inspect(key).isEmpty(), "Test key already occupied");
        // No cleanup is registered if dispatch fails or the creation receipt is lost.
        var stored = storage.upload(key, pdf);
        assertTrue(stored != null && key.equals(stored.objectKey())
                && stored.assetId() != null && !stored.assetId().isBlank()
                && "CLOUDINARY".equals(stored.provider()) && "image".equals(stored.resourceType())
                && "authenticated".equals(stored.deliveryType()) && "pdf".equals(stored.format())
                && stored.sizeBytes() == pdf.sizeBytes(), "Unconfirmed upload receipt");
        return new OwnedTestUpload(storage, stored);
    }

    StoredDocumentMetadata receipt() {
        return receipt;
    }

    @Override
    public void close() {
        var current = storage.inspect(receipt.objectKey());
        if (current.isEmpty()) {
            return;
        }
        assertTrue(receipt.equals(current.get()), "Asset identity changed, cleanup refused");
        storage.delete(receipt);
        assertTrue(storage.inspect(receipt.objectKey()).isEmpty(), "Cleanup not confirmed");
        // Preserve the live adapter's idempotent deletion check using only the original receipt.
        storage.delete(receipt);
        assertTrue(storage.inspect(receipt.objectKey()).isEmpty(), "Unexpected asset after cleanup");
    }
}
