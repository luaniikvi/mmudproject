package com.payment.orchestrator.service;

import com.payment.common.crypto.CryptoProvider;
import com.payment.common.crypto.EnvelopeEncryption;
import com.payment.common.crypto.JwtTokenProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.stripe.Stripe;
import com.stripe.model.PaymentIntent;
import com.stripe.param.PaymentIntentCreateParams;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@ConditionalOnProperty(name = "stripe.mock-mode", havingValue = "false")
@Service
public class PaymentOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(PaymentOrchestratorService.class);

    private final JwtTokenProvider jwtTokenProvider;
    private final CryptoProvider cryptoProvider;
    private final EnvelopeEncryption encryption;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${stripe.api-key}")
    private String stripeSecretKey;

    public PaymentOrchestratorService(JwtTokenProvider jwtTokenProvider,
                                       CryptoProvider cryptoProvider,
                                       EnvelopeEncryption encryption,
                                       KafkaTemplate<String, Object> kafkaTemplate) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.cryptoProvider = cryptoProvider;
        this.encryption = encryption;
        this.kafkaTemplate = kafkaTemplate;
    }

    @PostConstruct
    void initStripe() {
        Stripe.apiKey = stripeSecretKey;
    }

    /**
     * Create a Stripe PaymentIntent for the given order/amount.
     * Returns client_secret so frontend can confirm with Stripe Elements.
     */
    public PaymentSessionResponse createPaymentSession(String orderId, BigDecimal amount, String currency) {
        try {
            PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(amount.movePointRight(2).longValue()) // Convert to cents
                .setCurrency(currency.toLowerCase())
                .putMetadata("order_id", orderId)
                .setDescription("Payment for order " + orderId)
                .build();

            PaymentIntent intent = PaymentIntent.create(params);

            // Generate ephemeral token (one-time use)
            String ephemeralToken = UUID.randomUUID().toString();
            // In production: store in ephemeral_tokens table with TTL

            return new PaymentSessionResponse(
                intent.getClientSecret(),
                ephemeralToken,
                intent.getId()
            );
        } catch (Exception e) {
            log.error("Failed to create payment session", e);
            throw new RuntimeException("Payment session creation failed", e);
        }
    }

    /**
     * Capture a payment using Stripe PaymentIntent.
     * Generates JWS receipt signed by HSM/SoftHSM.
     */
    public CaptureResult capture(String orderId, String ephemeralToken,
                                  BigDecimal amount, String currency,
                                  String userId, String cavv, String eci) {
        try {
            // In production: validate ephemeral_token, check it's not used, bind to order

            PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(amount.movePointRight(2).longValue())
                .setCurrency(currency.toLowerCase())
                .putMetadata("order_id", orderId)
                .setConfirm(true)
                .build();

            PaymentIntent intent = PaymentIntent.create(params);

            // Create receipt data
            Map<String, Object> receiptData = new LinkedHashMap<>();
            receiptData.put("transaction_id", intent.getId());
            receiptData.put("order_id", orderId);
            receiptData.put("amount", amount.toPlainString());
            receiptData.put("currency", currency);
            receiptData.put("status", intent.getStatus());
            receiptData.put("user_id", userId);
            receiptData.put("captured_at", Instant.now().toString());
            if (cavv != null) receiptData.put("cavv", cavv);
            if (eci != null) receiptData.put("eci", eci);

            // Sign receipt with HSM
            String signedReceiptJws = jwtTokenProvider.createJwsReceipt(receiptData);

            // Envelope-encrypt transaction data for at-rest storage
            EnvelopeEncryption.EncryptedPayload encrypted =
                encryption.encryptString(receiptData.toString());

            // Build capture result
            CaptureResult result = new CaptureResult(
                UUID.randomUUID().toString(),
                intent.getId(),
                intent.getStatus(),
                amount,
                currency,
                signedReceiptJws,
                Instant.now()
            );

            // Publish event to Kafka for async processing
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("transaction_id", result.transactionId());
            event.put("psp_transaction_id", result.pspTransactionId());
            event.put("order_id", orderId);
            event.put("amount", amount);
            event.put("signed_receipt_jws", signedReceiptJws);
            event.put("timestamp", Instant.now().toString());

            kafkaTemplate.send("transaction_captured", orderId, event);

            return result;
        } catch (Exception e) {
            log.error("Payment capture failed for order {}", orderId, e);
            throw new RuntimeException("Payment capture failed: " + e.getMessage());
        }
    }

    // --- Response DTOs ---

    public record PaymentSessionResponse(
        String clientSecret,
        String ephemeralToken,
        String paymentIntentId
    ) {}

    public record CaptureResult(
        String transactionId,
        String pspTransactionId,
        String status,
        BigDecimal amount,
        String currency,
        String signedReceiptJws,
        Instant capturedAt
    ) {}
}
