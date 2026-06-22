package com.payment.common.crypto;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Software-based crypto provider for development and testing.
 * Generates in-memory keys — no external HSM required.
 * NOT FOR PRODUCTION. Use PKCS11CryptoProvider with SoftHSM/HSM instead.
 */
@Component
public class SoftCryptoProvider implements CryptoProvider {

    private final KeyPair jwtKeyPair;
    private final KeyPair receiptKeyPair;
    private final SecretKey masterWrappingKey;
    private final SecretKey hmacKey;
    private final SecureRandom secureRandom;

    public SoftCryptoProvider() {
        try {
            this.secureRandom = SecureRandom.getInstanceStrong();

            // EC P-256 for JWT signing
            KeyPairGenerator jwtGen = KeyPairGenerator.getInstance("EC");
            jwtGen.initialize(new ECGenParameterSpec("secp256r1"), secureRandom);
            this.jwtKeyPair = jwtGen.generateKeyPair();

            // EC P-256 for receipt signing
            KeyPairGenerator receiptGen = KeyPairGenerator.getInstance("EC");
            receiptGen.initialize(new ECGenParameterSpec("secp256r1"), secureRandom);
            this.receiptKeyPair = receiptGen.generateKeyPair();

            // AES-256 for key wrapping
            KeyGenerator aesGen = KeyGenerator.getInstance("AES");
            aesGen.init(256, secureRandom);
            this.masterWrappingKey = aesGen.generateKey();

            // HMAC-SHA256 key for audit chain
            KeyGenerator hmacGen = KeyGenerator.getInstance("HmacSHA256");
            this.hmacKey = hmacGen.generateKey();

        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize SoftCryptoProvider", e);
        }
    }

    @Override
    public byte[] signJwt(byte[] data) {
        return sign(data, jwtKeyPair.getPrivate());
    }

    @Override
    public boolean verifyJwt(byte[] data, byte[] signature) {
        return verify(data, signature, jwtKeyPair.getPublic());
    }

    @Override
    public byte[] signReceipt(byte[] data) {
        return sign(data, receiptKeyPair.getPrivate());
    }

    @Override
    public PublicKey getJwtPublicKey() {
        return jwtKeyPair.getPublic();
    }

    @Override
    public PublicKey getReceiptPublicKey() {
        return receiptKeyPair.getPublic();
    }

    @Override
    public byte[] wrapKey(SecretKey dek) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv = new byte[12];
            secureRandom.nextBytes(iv);
            cipher.init(Cipher.WRAP_MODE, masterWrappingKey, new GCMParameterSpec(128, iv));
            // Prepend IV to wrapped key for storage
            byte[] wrapped = cipher.wrap(dek);
            byte[] result = new byte[iv.length + wrapped.length];
            System.arraycopy(iv, 0, result, 0, iv.length);
            System.arraycopy(wrapped, 0, result, iv.length, wrapped.length);
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Key wrapping failed", e);
        }
    }

    @Override
    public SecretKey unwrapKey(byte[] wrappedWithIv) {
        try {
            // Extract IV from beginning
            byte[] iv = new byte[12];
            byte[] wrapped = new byte[wrappedWithIv.length - 12];
            System.arraycopy(wrappedWithIv, 0, iv, 0, 12);
            System.arraycopy(wrappedWithIv, 12, wrapped, 0, wrapped.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.UNWRAP_MODE, masterWrappingKey, new GCMParameterSpec(128, iv));
            return (SecretKey) cipher.unwrap(wrapped, "AES", Cipher.SECRET_KEY);
        } catch (Exception e) {
            throw new RuntimeException("Key unwrapping failed", e);
        }
    }

    @Override
    public SecretKey generateDEK() {
        try {
            KeyGenerator gen = KeyGenerator.getInstance("AES");
            gen.init(256, secureRandom);
            return gen.generateKey();
        } catch (Exception e) {
            throw new RuntimeException("DEK generation failed", e);
        }
    }

    @Override
    public byte[] computeHmac(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException("HMAC computation failed", e);
        }
    }

    @Override
    public String getJwtKeyId() {
        return "soft-jwt-01";
    }

    @Override
    public String getReceiptKeyId() {
        return "soft-receipt-01";
    }

    // --- Private helpers ---

    private byte[] sign(byte[] data, PrivateKey key) {
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(key, secureRandom);
            sig.update(data);
            return sig.sign();
        } catch (Exception e) {
            throw new RuntimeException("Signing failed", e);
        }
    }

    private boolean verify(byte[] data, byte[] signature, PublicKey key) {
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(key);
            sig.update(data);
            return sig.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }

    /** Export the JWT public key as base64-encoded X.509 */
    public String getJwtPublicKeyBase64() {
        return Base64.getEncoder().encodeToString(jwtKeyPair.getPublic().getEncoded());
    }
}
