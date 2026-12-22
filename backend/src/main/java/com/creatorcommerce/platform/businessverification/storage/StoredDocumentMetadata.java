package com.creatorcommerce.platform.businessverification.storage;

/** Internal storage metadata only. The original SHA-256 comes from ValidatedPdf, never a provider ETag. */
public record StoredDocumentMetadata(
        String provider,
        String assetId,
        String objectKey,
        String resourceType,
        String deliveryType,
        String format,
        long sizeBytes
) {
    @Override
    public String toString() {
        return "StoredDocumentMetadata[redacted]";
    }
}
