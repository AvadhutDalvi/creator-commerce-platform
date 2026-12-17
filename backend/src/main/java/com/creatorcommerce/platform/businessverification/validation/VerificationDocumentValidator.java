package com.creatorcommerce.platform.businessverification.validation;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
public final class VerificationDocumentValidator {
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Semaphore PARSERS = new Semaphore(2);

    /** Takes ownership of the received stream, including on metadata rejection. */
    public ValidatedPdf validate(String name, String mediaType, InputStream received) {
        try (received) {
            String safe = displayName(name);
            if (received == null || !"application/pdf".equalsIgnoreCase(mediaType)) {
                throw new IllegalArgumentException("A PDF file is required");
            }
            if (!PARSERS.tryAcquire()) {
                throw new IllegalStateException("PDF validation is busy");
            }
            try {
                byte[] bytes = received.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    throw new IllegalArgumentException("PDF exceeds the 5 MiB limit");
                }
                if (bytes.length < 8 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
                    throw invalid();
                }
                checkStructure(bytes);
                return new ValidatedPdf(safe, bytes);
            } finally {
                PARSERS.release();
            }
        } catch (IOException failure) {
            throw invalid();
        }
    }

    private static String displayName(String name) {
        if (name == null || name.length() > 1024) {
            throw invalid();
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC);
        if (normalized.matches("(?s).*[\\p{Cc}\\p{Cf}/\\\\:%].*") || normalized.contains("..")
                || !normalized.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw invalid();
        }
        String stem = normalized.substring(0, normalized.length() - 4).strip()
                .replaceAll("[^\\p{L}\\p{N}_ -]+", "_").replaceAll(" +", " ");
        if (stem.isBlank() || stem.length() > 251 || !stem.matches(".*[\\p{L}\\p{N}].*")) {
            throw invalid();
        }
        return stem + ".pdf";
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Provide a readable, unencrypted PDF with a safe filename");
    }

    // A thread timeout cannot stop a stuck parser. Bound its heap and lifetime in a disposable JVM.
    private static void checkStructure(byte[] bytes) {
        String classpath = System.getProperty("java.class.path");
        String main = PdfStructureCheck.class.getName();
        boolean packaged = VerificationDocumentValidator.class.getClassLoader().getClass().getName()
                .startsWith("org.springframework.boot.loader.");
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx96m", "-XX:ActiveProcessorCount=1", "-XX:-UsePerfData",
                "-Dloader.main=" + main, "-cp", classpath,
                packaged ? "org.springframework.boot.loader.launch.PropertiesLauncher" : main);
        builder.environment().clear();
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        try {
            Process parser = builder.start();
            try {
                Thread writer = Thread.startVirtualThread(() -> {
                    try (var stdin = parser.getOutputStream()) {
                        stdin.write(bytes);
                    } catch (IOException ignored) {
                        // The child may have terminated early. Only an explicit parse success is accepted.
                    }
                });
                if (!parser.waitFor(10, TimeUnit.SECONDS)) {
                    throw invalid();
                }
                writer.join();
                if (parser.exitValue() != PdfStructureCheck.ACCEPTED) {
                    throw invalid();
                }
            } finally {
                parser.destroyForcibly();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("PDF validation interrupted");
        } catch (IOException unavailable) {
            throw new IllegalStateException("PDF validation unavailable");
        }
    }
}
