package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import com.creatorcommerce.platform.businessverification.validation.VerificationDocumentValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit -Dtest only. No Spring context, application credentials or real documents. */
@EnabledIfEnvironmentVariable(named = "CLOUDINARY_INTEGRATION_TEST_ENABLED", matches = "(?i)true")
class CloudinaryPrivateDocumentLiveIT {
    @Test
    void syntheticRoundTrip() throws Exception {
        var config = new CloudinaryDocumentStorageConfiguration("true");
        var bytes = PdfFixture.synthetic(null);
        var pdf = new VerificationDocumentValidator().validate("fixture.pdf", "application/pdf",
                new ByteArrayInputStream(bytes));
        try (var http = config.verificationDownloadClient()) {
            var storage = config.documentStorageService(http, setting("CLOUD_NAME"), setting("API_KEY"),
                    setting("API_SECRET"), "60", "20");
            try (var upload = OwnedTestUpload.create(storage, pdf)) {
                var stored = upload.receipt();
                assertEquals(stored, storage.inspect(stored.objectKey()).orElseThrow());
                try (var original = storage.openOriginal(stored, pdf.sha256())) {
                    assertTrue(java.util.Arrays.equals(bytes, original.readAllBytes()));
                }
            }
        }
    }

    private String setting(String name) {
        String value = System.getenv("CLOUDINARY_TEST_" + name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing dedicated test setting");
        }
        return value;
    }
}
