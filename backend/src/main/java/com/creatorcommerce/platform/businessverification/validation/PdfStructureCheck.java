package com.creatorcommerce.platform.businessverification.validation;

import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.pdfparser.PDFStreamParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Parser process entry point. Only the exit code crosses back to the application. */
public final class PdfStructureCheck {
    static final int ACCEPTED = 10;

    private PdfStructureCheck() {
    }

    public static void main(String[] args) {
        try {
            byte[] bytes = System.in.readNBytes(VerificationDocumentValidator.MAX_BYTES + 1);
            if (valid(bytes)) {
                System.exit(ACCEPTED);
            }
        } catch (IOException | RuntimeException ignored) {
            // Includes unreadable, password-protected and malformed input.
        }
        System.exit(1);
    }

    private static boolean valid(byte[] bytes) throws IOException {
        int tail = Math.max(0, bytes.length - 1024);
        if (bytes.length > VerificationDocumentValidator.MAX_BYTES
                || !new String(bytes, tail, bytes.length - tail, StandardCharsets.ISO_8859_1)
                    .stripTrailing().endsWith("%%EOF")) {
            return false;
        }
        try (var input = new RandomAccessReadBuffer(bytes);
             var document = new PDFParser(input).parse(false)) {
            int expected = document.getNumberOfPages();
            if (document.isEncrypted() || expected < 1 || expected > 200) {
                return false;
            }
            int pages = 0;
            int tokens = 0;
            for (var page : document.getPages()) {
                if (++pages > expected || !(page.getMediaBox().getWidth() > 0)
                        || !(page.getMediaBox().getHeight() > 0)) {
                    return false;
                }
                var stream = new PDFStreamParser(page);
                try {
                    while (stream.parseNextToken() != null) {
                        if (++tokens > 1_000_000) {
                            return false;
                        }
                    }
                } finally {
                    stream.close();
                }
            }
            return pages == expected;
        }
    }
}
