package com.payment.orchestrator.controller;

import com.payment.common.crypto.JwtTokenProvider;
import com.payment.orchestrator.service.MockPaymentService;
import com.payment.orchestrator.service.PaymentOrchestratorService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    // Use real Stripe if available, otherwise fall back to mock
    @Autowired(required = false)
    private PaymentOrchestratorService stripeService;

    @Autowired(required = false)
    private MockPaymentService mockService;

    private final JwtTokenProvider jwtTokenProvider;

    public PaymentController(JwtTokenProvider jwtTokenProvider) {
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @PostMapping("/create-session")
    public ResponseEntity<?> createSession(@RequestBody Map<String, Object> request) {
        String orderId = (String) request.get("orderId");
        BigDecimal amount = new BigDecimal(request.get("amount").toString());
        String currency = (String) request.getOrDefault("currency", "USD");

        if (stripeService != null) {
            var session = stripeService.createPaymentSession(orderId, amount, currency);
            return ResponseEntity.ok(Map.of(
                "clientSecret", session.clientSecret(),
                "ephemeralToken", session.ephemeralToken(),
                "paymentIntentId", session.paymentIntentId(),
                "mode", "stripe"
            ));
        } else {
            var session = mockService.createSession(orderId, amount, currency);
            return ResponseEntity.ok(Map.of(
                "clientSecret", session.clientSecret(),
                "ephemeralToken", session.ephemeralToken(),
                "paymentIntentId", session.paymentIntentId(),
                "mode", "mock"
            ));
        }
    }

    @PostMapping("/capture")
    public ResponseEntity<?> capture(@RequestBody Map<String, Object> request,
                                      HttpServletRequest httpRequest) {
        String orderId = (String) request.get("orderId");
        String ephemeralToken = (String) request.get("ephemeralToken");
        BigDecimal amount = new BigDecimal(request.get("amount").toString());
        String currency = (String) request.getOrDefault("currency", "USD");
        String cavv = (String) request.get("threeDsResultCavv");
        String eci = (String) request.get("threeDsResultEci");
        String userId = extractUserId(httpRequest);

        if (stripeService != null) {
            var result = stripeService.capture(orderId, ephemeralToken, amount, currency, userId, cavv, eci);
            return ResponseEntity.ok(Map.of(
                "transactionId", result.transactionId(),
                "pspTransactionId", result.pspTransactionId(),
                "status", result.status(),
                "amount", result.amount(),
                "currency", result.currency(),
                "signedReceiptJws", result.signedReceiptJws(),
                "capturedAt", result.capturedAt().toString(),
                "mode", "stripe"
            ));
        } else {
            log.info("Using mock payment mode for order {}", orderId);
            var result = mockService.capture(orderId, ephemeralToken, amount, currency, userId, cavv, eci);
            return ResponseEntity.ok(Map.of(
                "transactionId", result.transactionId(),
                "pspTransactionId", result.transactionId(),
                "status", result.status(),
                "amount", result.amount(),
                "currency", result.currency(),
                "signedReceiptJws", result.signedReceiptJws(),
                "capturedAt", result.capturedAt().toString(),
                "mode", "mock"
            ));
        }
    }

    @PostMapping("/webhooks/stripe")
    public ResponseEntity<?> stripeWebhook(@RequestBody String payload,
                                            @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        return ResponseEntity.ok(Map.of("received", true));
    }

    private String extractUserId(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return jwtTokenProvider.verifyAccessToken(auth.substring(7))
                    .map(claims -> claims.subject())
                    .orElseThrow(() -> new com.payment.common.exception.AuthenticationException("Invalid token"));
        }
        throw new com.payment.common.exception.AuthenticationException("No token provided");
    }
}
