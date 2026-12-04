package com.creatorcommerce.platform.social.service;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class TokenEncryptionServiceTest {

    private String testKey() {
        return Base64.getEncoder().encodeToString(new byte[32]);
    }

    @Test
    void encryptAndDecryptReturnsOriginalToken() {
        TokenEncryptionService service =
                new TokenEncryptionService(testKey());

        String originalToken = "test-social-access-token";

        String encrypted = service.encrypt(originalToken);
        String decrypted = service.decrypt(encrypted);

        assertNotEquals(originalToken, encrypted);
        assertEquals(originalToken, decrypted);
    }

    @Test
    void encryptingSameTokenProducesDifferentCiphertexts() {
        TokenEncryptionService service =
                new TokenEncryptionService(testKey());

        String token = "same-test-token";

        String first = service.encrypt(token);
        String second = service.encrypt(token);

        assertNotEquals(first, second);
        assertEquals(token, service.decrypt(first));
        assertEquals(token, service.decrypt(second));
    }

    @Test
    void rejectsEncryptionKeyWithIncorrectLength() {
        String invalidKey = Base64.getEncoder()
                .encodeToString(new byte[16]);

        assertThrows(
                IllegalArgumentException.class,
                () -> new TokenEncryptionService(invalidKey)
        );
    }
}