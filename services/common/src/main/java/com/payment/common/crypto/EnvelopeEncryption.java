package com.payment.common.crypto;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Envelope Encryption utility.
 * Pattern: Generate DEK → encrypt data with DEK → wrap DEK with master key.
 * Used for encrypting transaction data at rest.
 *
 * Format: base64(IV[12] || ciphertext[?] || GCM_tag[16])
 */
@Component
public class EnvelopeEncryption {

    private final CryptoProvider cryptoProvider;
    private final SecureRandom secureRandom;

    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128; // bits

    public EnvelopeEncryption(CryptoProvider cryptoProvider) {
        this.cryptoProvider = cryptoProvider;
        this.secureRandom = new SecureRandom();
    }

    /**
     * Encrypt data using envelope encryption.
     * @return EncryptedPayload containing ciphertext and wrapped DEK.
     */
    public EncryptedPayload encrypt(byte[] plaintext) {
        try {
            // 1. Generate random DEK
            SecretKey dek = cryptoProvider.generateDEK();

            // 2. Encrypt data with DEK
            byte[] iv = new byte[GCM_IV_LENGTH];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, dek, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);

            // 3. Wrap DEK with master key
            byte[] wrappedDek = cryptoProvider.wrapKey(dek);

            // Combine IV + ciphertext for storage
            byte[] encryptedData = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, encryptedData, 0, iv.length);
            System.arraycopy(ciphertext, 0, encryptedData, iv.length, ciphertext.length);

            return new EncryptedPayload(encryptedData, wrappedDek);
        } catch (Exception e) {
            throw new RuntimeException("Envelope encryption failed", e);
        }
    }

    /**
     * Decrypt data using envelope encryption.
     */
    public byte[] decrypt(byte[] encryptedData, byte[] wrappedDek) {
        try {
            // 1. Unwrap DEK
            SecretKey dek = cryptoProvider.unwrapKey(wrappedDek);

            // 2. Extract IV from ciphertext
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] ciphertext = new byte[encryptedData.length - GCM_IV_LENGTH];
            System.arraycopy(encryptedData, 0, iv, 0, GCM_IV_LENGTH);
            System.arraycopy(encryptedData, GCM_IV_LENGTH, ciphertext, 0, ciphertext.length);

            // 3. Decrypt
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.DECRYPT_MODE, dek, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            return cipher.doFinal(ciphertext);
        } catch (Exception e) {
            throw new RuntimeException("Envelope decryption failed", e);
        }
    }

    /**
     * Convenience: encrypt a string.
     */
    public EncryptedPayload encryptString(String data) {
        return encrypt(data.getBytes());
    }

    /**
     * Convenience: decrypt to string.
     */
    public String decryptString(byte[] encryptedData, byte[] wrappedDek) {
        return new String(decrypt(encryptedData, wrappedDek));
    }

    /**
     * Generate a cryptographically random UUID-like token (for refresh tokens).
     */
    public String generateSecureToken() {
        byte[] bytes = new byte[24]; // 192 bits
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record EncryptedPayload(byte[] encryptedData, byte[] wrappedDek) {}
}
