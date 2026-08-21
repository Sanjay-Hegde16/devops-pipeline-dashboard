package com.devops.dashboard;

import com.devops.dashboard.security.SecretCipher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretCipherTest {

    private static final String TOKEN = "eyJhbGciOiJSUzI1NiIsImtpZCI6ImRhc2hib2FyZC1yZWFkZXIifQ.payload.signature";

    @Test
    void roundTripsASecret() {
        SecretCipher cipher = new SecretCipher("a-long-development-key");
        String stored = cipher.encrypt(TOKEN);

        assertNotEquals(TOKEN, stored, "the token must not be stored in the clear");
        assertTrue(stored.startsWith("v1:"), "the format should be marked");
        assertEquals(TOKEN, cipher.decrypt(stored));
        assertFalse(cipher.isEphemeral());
    }

    @Test
    void encryptsTheSameValueDifferentlyEachTime() {
        SecretCipher cipher = new SecretCipher("a-long-development-key");
        assertNotEquals(cipher.encrypt(TOKEN), cipher.encrypt(TOKEN),
                "a fresh IV per write means identical secrets do not look identical");
    }

    @Test
    void acceptsABase64Key() {
        // 32 bytes, as `openssl rand -base64 32` produces
        String key = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
        SecretCipher cipher = new SecretCipher(key);
        assertEquals(TOKEN, cipher.decrypt(cipher.encrypt(TOKEN)));
    }

    @Test
    void refusesToReadSomethingEncryptedWithAnotherKey() {
        String stored = new SecretCipher("first-key").encrypt(TOKEN);
        assertNull(new SecretCipher("second-key").decrypt(stored),
                "a value from another key should come back null, not garbage");
    }

    @Test
    void refusesToReadATamperedValue() {
        SecretCipher cipher = new SecretCipher("a-long-development-key");
        String stored = cipher.encrypt(TOKEN);
        String tampered = stored.substring(0, stored.length() - 4) + "AAAA";
        assertNull(cipher.decrypt(tampered), "GCM authentication should reject an edited row");
    }

    @Test
    void passesThroughValuesThatWereNeverEncrypted() {
        SecretCipher cipher = new SecretCipher("a-long-development-key");
        assertEquals("plain-token", cipher.decrypt("plain-token"));
        assertNull(cipher.decrypt(null));
        assertNull(cipher.encrypt(""));
    }

    @Test
    void generatesAKeyWhenNoneIsConfigured() {
        SecretCipher cipher = new SecretCipher("   ");
        assertTrue(cipher.isEphemeral(), "the UI needs to warn that saved secrets will not survive a restart");
        assertEquals(TOKEN, cipher.decrypt(cipher.encrypt(TOKEN)), "it still works within one run");
    }
}
