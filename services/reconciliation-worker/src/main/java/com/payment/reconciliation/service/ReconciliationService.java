package com.payment.reconciliation.service;

import com.payment.common.crypto.CryptoProvider;
import com.payment.common.crypto.JwtTokenProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Reconciliation Worker — Phase 6.
 * Consumes Kafka events, performs settlement matching, generates reports.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final JwtTokenProvider jwtTokenProvider;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final List<Map<String, Object>> pendingTransactions = Collections.synchronizedList(new ArrayList<>());

    public ReconciliationService(JwtTokenProvider jwtTokenProvider, KafkaTemplate<String, Object> kafkaTemplate) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.kafkaTemplate = kafkaTemplate;
    }

    @KafkaListener(topics = "transaction_captured", groupId = "reconciliation-worker")
    public void onTransactionCaptured(Map<String, Object> event) {
        log.info("Reconciliation received: tx={}, order={}", event.get("transaction_id"), event.get("order_id"));

        // Verify JWS receipt signature
        String signedReceipt = (String) event.get("signed_receipt_jws");
        if (signedReceipt != null) {
            boolean valid = verifyReceipt(signedReceipt);
            log.info("Receipt signature verification: {}", valid ? "VALID" : "INVALID");
            if (!valid) {
                log.error("ALERT: Invalid receipt signature for tx={}", event.get("transaction_id"));
            }
        }

        pendingTransactions.add(event);

        // Update order status
        kafkaTemplate.send("order_status_update", (String) event.get("order_id"), Map.of(
            "order_id", event.get("order_id"),
            "status", "completed",
            "transaction_id", event.get("transaction_id")
        ));
    }

    @Scheduled(cron = "${reconciliation.schedule:0 0 */6 * * *}")
    public void runReconciliation() {
        String batchRef = "REC-" + Instant.now().toString().substring(0, 10) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        log.info("Starting reconciliation batch: {}", batchRef);

        int matched = 0;
        int discrepancies = 0;
        int missing = 0;

        // In production: fetch PSP settlement report, decrypt transactions, match
        // For PoC: simulate matching with pending transactions
        for (var tx : pendingTransactions) {
            matched++;
        }

        Map<String, Object> summary = Map.of(
            "batch_reference", batchRef,
            "total_transactions", pendingTransactions.size(),
            "matched_count", matched,
            "discrepancy_count", discrepancies,
            "missing_count", missing,
            "timestamp", Instant.now().toString()
        );

        // Sign reconciliation summary with HSM
        String signedSummary = jwtTokenProvider.createJwsReceipt(summary);
        log.info("Reconciliation complete: {} matched, {} discrepancies. Signed: {}", matched, discrepancies, signedSummary.substring(0, 50) + "...");

        kafkaTemplate.send("reconciliation_completed", batchRef, Map.of(
            "batch_reference", batchRef,
            "summary", summary,
            "signed_summary", signedSummary
        ));
    }

    @Scheduled(fixedRate = 60000)
    public void reportMetrics() {
        log.info("Pending transactions for reconciliation: {}", pendingTransactions.size());
    }

    private boolean verifyReceipt(String jws) {
        try {
            return jwtTokenProvider.verifyAccessToken(jws).isPresent();
        } catch (Exception e) {
            return false;
        }
    }
}
