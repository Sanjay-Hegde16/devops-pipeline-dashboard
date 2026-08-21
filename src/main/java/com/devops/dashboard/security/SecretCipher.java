package com.devops.dashboard.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts the credentials users type into the dashboard before they are stored.
 *
 * <p>Cluster tokens and kubeconfig files are as good as cluster access, so they
 * are never written to the database in the clear. AES-GCM is used, which also
 * authenticates the ciphertext: a row edited by hand fails to decrypt rather
 * than decrypting to something else.</p>
 *
 * <p>The key comes from {@code app.secret-key} ({@code APP_SECRET_KEY}). Set it
 * to a long random string and keep it out of the repository. Without it a key is
 * generated for the lifetime of the process, which is fine for a local run with
 * the in-memory database but means saved credentials cannot be read back after a
 * restart: the service says so loudly at startup.</p>
 */
@Component
public class SecretCipher {

    private static final Logger log = LoggerFactory.getLogger(SecretCipher.class);

    /** Marks the format so the scheme can change later without guessing. */
    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final boolean ephemeral;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(@Value("${app.secret-key:}") String configuredKey) {
        if (configuredKey != null && !configuredKey.trim().isEmpty()) {
            this.key = keyFrom(configuredKey.trim());
            this.ephemeral = false;
        } else {
            this.key = randomKey();
            this.ephemeral = true;
            log.warn("APP_SECRET_KEY is not set, so a temporary encryption key was generated. "
                    + "Connections saved now cannot be decrypted after a restart. "
                    + "Set APP_SECRET_KEY to a long random string in any environment you care about.");
        }
    }

    /** True when secrets will not survive a restart, surfaced in the UI as a warning. */
    public boolean isEphemeral() {
        return ephemeral;
    }

    public String encrypt(String plainText) {
        if (plainText == null || plainText.isEmpty()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("Could not encrypt a stored secret: " + e.getMessage(), e);
        }
    }

    /**
     * @return the plain text, or null when the value cannot be read back (for
     *         example after a restart with a generated key)
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return null;
        }
        if (!stored.startsWith(PREFIX)) {
            // Values written before encryption existed, or seeded by hand.
            return stored;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                return null;
            }
            byte[] iv = new byte[IV_BYTES];
            byte[] cipherText = new byte[combined.length - IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            System.arraycopy(combined, IV_BYTES, cipherText, 0, cipherText.length);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("A stored secret could not be decrypted ({}). Re-enter the credentials for that connection.",
                    e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Accepts either a base64 encoded 16/24/32 byte key or any passphrase, which
     * is hashed to 256 bits. Both mean nobody has to think about key length.
     */
    private SecretKey keyFrom(String configured) {
        try {
            byte[] decoded = Base64.getDecoder().decode(configured);
            if (decoded.length == 16 || decoded.length == 24 || decoded.length == 32) {
                return new SecretKeySpec(decoded, "AES");
            }
        } catch (IllegalArgumentException notBase64) {
            // fall through to hashing
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(configured.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(digest, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("Could not derive an encryption key: " + e.getMessage(), e);
        }
    }

    private SecretKey randomKey() {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (Exception e) {
            throw new IllegalStateException("Could not generate an encryption key: " + e.getMessage(), e);
        }
    }
}
