package com.payment.common.crypto;

import java.security.PrivateKey;
import java.security.PublicKey;
import javax.crypto.SecretKey;

/**
 * Abstraction for cryptographic operations.
 * Implementations: SoftCryptoProvider (dev), PKCS11CryptoProvider (SoftHSM).
 */
public interface CryptoProvider {

    /** Sign data with the JWT signing key (EC P-256) */
    byte[] signJwt(byte[] data);

    /** Verify JWT signature */
    boolean verifyJwt(byte[] data, byte[] signature);

    /** Sign receipt data for non-repudiation */
    byte[] signReceipt(byte[] data);

    /** Get public key for JWT verification */
    PublicKey getJwtPublicKey();

    /** Get public key for receipt verification */
    PublicKey getReceiptPublicKey();

    /** Wrap (encrypt) a DEK with the master wrapping key */
    byte[] wrapKey(SecretKey dek);

    /** Unwrap (decrypt) a DEK with the master wrapping key */
    SecretKey unwrapKey(byte[] wrappedKey);

    /** Generate a random AES-256-GCM Data Encryption Key */
    SecretKey generateDEK();

    /** Compute HMAC-SHA256 for audit chain */
    byte[] computeHmac(byte[] data);

    /** Get the key ID for the JWT signing key */
    String getJwtKeyId();

    /** Get the key ID for the receipt signing key */
    String getReceiptKeyId();
}
