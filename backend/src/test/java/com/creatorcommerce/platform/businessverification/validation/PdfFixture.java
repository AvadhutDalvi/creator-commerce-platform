package com.creatorcommerce.platform.businessverification.validation;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class PdfFixture {
    private PdfFixture() {
    }

    public static byte[] synthetic(String password) throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage();
            document.addPage(page);
            try (var content = new PDPageContentStream(document, page)) {
                content.addRect(50, 50, 100, 100);
                content.stroke();
            }
            if (password != null) {
                var policy = new StandardProtectionPolicy("fixture-owner", password, new AccessPermission());
                policy.setEncryptionKeyLength(256);
                document.protect(policy);
            }
            document.save(output);
            return output.toByteArray();
        }
    }
}
