package com.payment.orchestrator.service;

import com.payment.common.crypto.CryptoProvider;
import com.payment.common.crypto.EnvelopeEncryption;
import com.payment.common.crypto.JwtTokenProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Mock Payment Service — simulates Stripe PaymentIntent without external API calls.
 * Activated when stripe.mock-mode=true (or when STRIPE_SECRET_KEY is not set).
 *
 * This enables running the full payment flow offline for NT219 experiments,
 * focusing on the cryptographic operations (JWT signing, receipt signing,
 * envelope encryption) without needing a Stripe account.
 */
@Service
@ConditionalOnProperty(name = "stripe.mock-mode", havingValue = "true", matchIfMissing = true)
public class MockPaymentService {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentService.class);

    private final JwtTokenProvider jwtTokenProvider;
    private final CryptoProvider cryptoProvider;
    private final EnvelopeEncryption encryption;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public MockPaymentService(JwtTokenProvider jwtTokenProvider,
                               CryptoProvider cryptoProvider,
                               EnvelopeEncryption encryption,
                               KafkaTemplate<String, Object> kafkaTemplate) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.cryptoProvider = cryptoProvider;
        this.encryption = encryption;
        this.kafkaTemplate = kafkaTemplate;
        log.info("🎭 Mock Payment Mode activated — no external PSP calls");
    }

    /**
     * Simulate creating a payment session (like Stripe PaymentIntent).
     */
    public MockPaymentSession createSession(String orderId, BigDecimal amount, String currency) {
        String paymentIntentId = "pi_mock_" + UUID.randomUUID().toString().substring(0, 12);
        String ephemeralToken = "tok_ephem_" + UUID.randomUUID().toString().substring(0, 16);
        String clientSecret = paymentIntentId + "_secret_" + UUID.randomUUID().toString().substring(0, 8);

        log.info("Mock session created: pi={}, amount={} {}", paymentIntentId, amount, currency);
        return new MockPaymentSession(clientSecret, ephemeralToken, paymentIntentId);
    }

    /**
     * Simulate capturing a payment.
     * Performs REAL cryptographic operations:
     *   - JWS receipt signing (ECDSA P-256 via SoftHSM/HSM)
     *   - Envelope encryption of transaction data
     *   - Kafka event publishing for async processing
     */
    public MockCaptureResult capture(String orderId, String ephemeralToken,
                                      BigDecimal amount, String currency,
                                      String userId, String cavv, String eci) {
        String transactionId = "txn_mock_" + UUID.randomUUID().toString().substring(0, 12);

        // Build receipt data with all transaction details
        Map<String, Object> receiptData = new LinkedHashMap<>();
        receiptData.put("transaction_id", transactionId);
        receiptData.put("order_id", orderId);
        receiptData.put("amount", amount.toPlainString());
        receiptData.put("currency", currency);
        receiptData.put("status", "succeeded");
        receiptData.put("user_id", userId);
        receiptData.put("captured_at", Instant.now().toString());
        receiptData.put("mock_mode", true);

        // Add 3DS data if present
        if (cavv != null) receiptData.put("cavv", cavv);
        if (eci != null) receiptData.put("eci", eci);

        // 🎯 REAL cryptographic operation: Sign receipt with ECDSA P-256 via HSM
        String signedReceiptJws = jwtTokenProvider.createJwsReceipt(receiptData);
        log.info("JWS receipt signed. Signature: {}...", signedReceiptJws.substring(signedReceiptJws.lastIndexOf('.') + 1, Math.min(signedReceiptJws.length(), signedReceiptJws.lastIndexOf('.') + 20)));

        // 🎯 REAL cryptographic operation: Envelope encryption for data-at-rest
        EnvelopeEncryption.EncryptedPayload encrypted = encryption.encryptString(receiptData.toString());
        log.info("Transaction data encrypted with envelope encryption (AES-256-GCM)");

        // Publish event to Kafka for reconciliation
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("transaction_id", transactionId);
        event.put("psp_transaction_id", transactionId);
        event.put("order_id", orderId);
        event.put("amount", amount);
        event.put("currency", currency);
        event.put("signed_receipt_jws", signedReceiptJws);
        event.put("timestamp", Instant.now().toString());

        kafkaTemplate.send("transaction_captured", orderId, event);
        log.info("Event published to Kafka topic: transaction_captured");

        return new MockCaptureResult(transactionId, "succeeded", amount, currency, signedReceiptJws, Instant.now());
    }

    // --- DTOs ---

    public record MockPaymentSession(String clientSecret, String ephemeralToken, String paymentIntentId) {}

    public record MockCaptureResult(
        String transactionId,
        String status,
        BigDecimal amount,
        String currency,
        String signedReceiptJws,
        Instant capturedAt
    ) {}
}
