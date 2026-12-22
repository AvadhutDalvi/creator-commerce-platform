package com.creatorcommerce.platform.businessverification.storage;

import com.creatorcommerce.platform.businessverification.validation.ValidatedPdf;

import java.io.InputStream;
import java.util.Optional;

/** Internal references come from a server-side reservation or persisted document. */
public interface DocumentStorageService {
    StoredDocumentMetadata upload(String reservedObjectKey, ValidatedPdf pdf);

    Optional<StoredDocumentMetadata> inspect(String reservedObjectKey);

    /** Caller closes the original after delivery. Verify against the independent V14 checksum first. */
    InputStream openOriginal(StoredDocumentMetadata document, String expectedSha256);

    void delete(StoredDocumentMetadata document);
}
