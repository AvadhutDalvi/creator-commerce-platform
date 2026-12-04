package com.creatorcommerce.platform.social.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

@Service
public class TokenEncryptionService {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int NONCE_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int KEY_LENGTH_BYTES = 32;

    private final SecretKeySpec secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenEncryptionService(
            @Value("${social.token-encryption-key}") String base64Key) {

        byte[] keyBytes;

        try {
            keyBytes = Base64.getDecoder().decode(base64Key);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Social token encryption key must be valid Base64.");
        }

        if (keyBytes.length != KEY_LENGTH_BYTES) {
            Arrays.fill(keyBytes, (byte) 0);
            throw new IllegalArgumentException(
                    "Social token encryption key must decode to 32 bytes.");
        }

        this.secretKey = new SecretKeySpec(keyBytes, "AES");
        Arrays.fill(keyBytes, (byte) 0);
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new IllegalArgumentException("Plaintext must not be empty.");
        }

        byte[] nonce = new byte[NONCE_LENGTH_BYTES];
        secureRandom.nextBytes(nonce);

        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec =
                    new GCMParameterSpec(TAG_LENGTH_BITS, nonce);

            cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec);

            byte[] encryptedData = cipher.doFinal(
                    plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8));

            byte[] combined = new byte[nonce.length + encryptedData.length];

            System.arraycopy(nonce, 0, combined, 0, nonce.length);
            System.arraycopy(
                    encryptedData, 0, combined, nonce.length,
                    encryptedData.length);

            return Base64.getEncoder().encodeToString(combined);

        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(
                    "Unable to encrypt social token.", exception);
        }
    }

    public String decrypt(String encryptedValue) {
        if (encryptedValue == null || encryptedValue.isBlank()) {
            throw new IllegalArgumentException(
                    "Encrypted value must not be empty.");
        }

        byte[] combined;

        try {
            combined = Base64.getDecoder().decode(encryptedValue);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Encrypted value must be valid Base64.");
        }

        if (combined.length <= NONCE_LENGTH_BYTES + 16) {
            throw new IllegalArgumentException(
                    "Encrypted value is too short.");
        }

        byte[] nonce = Arrays.copyOfRange(
                combined, 0, NONCE_LENGTH_BYTES);

        byte[] encryptedData = Arrays.copyOfRange(
                combined, NONCE_LENGTH_BYTES, combined.length);

        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec =
                    new GCMParameterSpec(TAG_LENGTH_BITS, nonce);

            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameterSpec);

            byte[] plaintext = cipher.doFinal(encryptedData);

            return new String(
                    plaintext,
                    java.nio.charset.StandardCharsets.UTF_8);

        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(
                    "Unable to decrypt social token. "
                            + "The data may be invalid or the key may differ.",
                    exception);
        } finally {
            Arrays.fill(combined, (byte) 0);
            Arrays.fill(encryptedData, (byte) 0);
        }
    }
}