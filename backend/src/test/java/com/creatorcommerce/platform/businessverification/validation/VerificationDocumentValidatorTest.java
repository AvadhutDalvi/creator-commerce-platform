package com.creatorcommerce.platform.businessverification.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class VerificationDocumentValidatorTest {
    private final VerificationDocumentValidator validator = new VerificationDocumentValidator();

    @Test
    void acceptsSyntheticPdfAndClosesStreamWithoutExposingMutableBytes() throws Exception {
        byte[] bytes = PdfFixture.synthetic(null);
        var source = new Source(bytes);
        var pdf = validator.validate(" Tax <proof>  2026.PDF", "application/pdf", source);
        assertTrue(source.closed);
        assertEquals("Tax _proof_ 2026.pdf", pdf.fileName());
        assertEquals(bytes.length, pdf.sizeBytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), pdf.sha256());
        pdf.copyBytes()[0] = 0;
        assertArrayEquals(bytes, pdf.copyBytes());
    }

    @Test
    void rejectsEmptyRenamedAndMalformedDocuments() throws Exception {
        var real = PdfFixture.synthetic(null);
        for (byte[] payload : new byte[][] {new byte[0], "renamed plain text".getBytes(),
                "%PDF-1.7\nnot readable\n%%EOF".getBytes(), Arrays.copyOf(real, real.length - 20)}) {
            reject("proof.pdf", "application/pdf", payload);
        }
        reject("proof.pdf", "text/plain", real);
        reject("proof.bin", "application/pdf", real);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../tax.pdf", "..\\tax.pdf", "C:\\tax.pdf", "a%2fb.pdf", ".pdf", "bad\nname.pdf",
            "sub/file.pdf", "bad\u202ename.pdf", "foo.pdf.exe"})
    void rejectsUnsafeNames(String name) throws Exception {
        reject(name, "application/pdf", PdfFixture.synthetic(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "locked"})
    void rejectsEncryptionEvenWithEmptyUserPassword(String password) throws Exception {
        reject("test.pdf", "application/pdf", PdfFixture.synthetic(password));
    }

    @Test
    void acceptsExactlyFiveMiB() throws Exception {
        byte[] bytes = PdfFixture.synthetic(null);
        int trailer = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).lastIndexOf("startxref");
        assertTrue(trailer > 0);
        byte[] padded = Arrays.copyOf(bytes, VerificationDocumentValidator.MAX_BYTES);
        int tail = padded.length - (bytes.length - trailer);
        Arrays.fill(padded, trailer, tail, (byte) ' ');
        padded[tail - 1] = '\n';
        System.arraycopy(bytes, trailer, padded, tail, bytes.length - trailer);
        assertEquals(padded.length, validator.validate("boundary.pdf", "application/pdf", new Source(padded)).sizeBytes());
    }

    @Test
    void oversizedInputStopsAtLimitPlusOne() {
        class Unlimited extends InputStream {
            int count;
            boolean closed;

            @Override public int read() {
                if (++count > VerificationDocumentValidator.MAX_BYTES + 1) {
                    fail("Validator read beyond the limit");
                }
                return 0;
            }

            @Override public void close() {
                closed = true;
            }
        }
        var input = new Unlimited();
        assertThrows(IllegalArgumentException.class, () -> validator.validate("test.pdf", "application/pdf", input));
        assertEquals(VerificationDocumentValidator.MAX_BYTES + 1, input.count);
        assertTrue(input.closed);
    }

    private void reject(String name, String type, byte[] bytes) {
        Source source = new Source(bytes);
        var error = assertThrows(IllegalArgumentException.class, () -> validator.validate(name, type, source));
        assertTrue(source.closed);
        assertNull(error.getCause());
        assertFalse(error.getMessage().contains("PDFBox"));
    }

    private static class Source extends ByteArrayInputStream {
        boolean closed;

        Source(byte[] bytes) {
            super(bytes);
        }

        @Override public void close() throws IOException {
            closed = true;
            super.close();
        }
    }
}
