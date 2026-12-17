package com.creatorcommerce.platform.businessverification.validation;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Created only by the validator. The SDK requires a byte array, so give it one defensive copy. */
public final class ValidatedPdf {
    private final String fileName;
    private final byte[] bytes;
    private final String sha256;

    ValidatedPdf(String fileName, byte[] bytes) {
        this.fileName = fileName;
        this.bytes = bytes;
        try {
            sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    public String fileName() {
        return fileName;
    }

    public int sizeBytes() {
        return bytes.length;
    }

    public String sha256() {
        return sha256;
    }

    public byte[] copyBytes() {
        return bytes.clone();
    }
}
