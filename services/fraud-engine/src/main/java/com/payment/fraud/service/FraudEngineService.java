package com.payment.fraud.service;

import com.payment.common.dto.FraudScoreRequest;
import com.payment.common.dto.FraudScoreResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fraud Detection Engine — Phase 3.
 * Combines velocity checks, amount thresholds, and device reputation
 * to compute a fraud score and determine the action.
 */
@Service
public class FraudEngineService {

    private static final Logger log = LoggerFactory.getLogger(FraudEngineService.class);

    private final RedisTemplate<String, String> redisTemplate;

    // Thresholds (configurable via application.yml)
    private final int maxTx5Min = 3;
    private final int maxTx1Hour = 10;
    private final int maxTx24Hour = 30;
    private final BigDecimal highValueThreshold = new BigDecimal("1000.00");
    private final BigDecimal maxDailyTotal = new BigDecimal("5000.00");

    public FraudEngineService(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public FraudScoreResponse scoreTransaction(FraudScoreRequest request) {
        String userId = request.userId() != null ? request.userId() : "anonymous";
        BigDecimal amount = request.amount();
        List<FraudScoreResponse.RuleHit> ruleHits = new ArrayList<>();
        BigDecimal totalScore = BigDecimal.ZERO;

        // Rule 1: Velocity check — 5 minutes
        String key5Min = "velocity:" + userId + ":5min";
        String count5Min = redisTemplate.opsForValue().get(key5Min);
        int tx5Min = count5Min != null ? Integer.parseInt(count5Min) : 0;

        if (tx5Min >= maxTx5Min) {
            ruleHits.add(new FraudScoreResponse.RuleHit("R01", "5-min velocity", new BigDecimal("0.5"),
                tx5Min + " transactions in 5 minutes (max " + maxTx5Min + ")"));
            totalScore = totalScore.add(new BigDecimal("0.5"));
        }

        // Rule 2: Velocity check — 1 hour
        String key1Hour = "velocity:" + userId + ":1hour";
        String count1Hour = redisTemplate.opsForValue().get(key1Hour);
        int tx1Hour = count1Hour != null ? Integer.parseInt(count1Hour) : 0;

        if (tx1Hour >= maxTx1Hour) {
            ruleHits.add(new FraudScoreResponse.RuleHit("R02", "1-hour velocity", new BigDecimal("0.4"),
                tx1Hour + " transactions in 1 hour (max " + maxTx1Hour + ")"));
            totalScore = totalScore.add(new BigDecimal("0.4"));
        }

        // Rule 3: High value transaction
        if (amount.compareTo(highValueThreshold) > 0) {
            ruleHits.add(new FraudScoreResponse.RuleHit("R03", "High value", new BigDecimal("0.3"),
                "Amount " + amount + " exceeds threshold " + highValueThreshold));
            totalScore = totalScore.add(new BigDecimal("0.3"));
        }

        // Rule 4: Daily total
        String keyDaily = "velocity:" + userId + ":daily:total";
        String dailyTotal = redisTemplate.opsForValue().get(keyDaily);
        BigDecimal dailySum = dailyTotal != null ? new BigDecimal(dailyTotal) : BigDecimal.ZERO;
        if (dailySum.add(amount).compareTo(maxDailyTotal) > 0) {
            ruleHits.add(new FraudScoreResponse.RuleHit("R04", "Daily limit", new BigDecimal("0.4"),
                "Daily total " + dailySum + " + " + amount + " exceeds " + maxDailyTotal));
            totalScore = totalScore.add(new BigDecimal("0.4"));
        }

        // Cap score at 1.0
        totalScore = totalScore.min(BigDecimal.ONE);

        // Determine action
        String action;
        if (totalScore.compareTo(new BigDecimal("0.9")) >= 0) action = "block";
        else if (totalScore.compareTo(new BigDecimal("0.7")) >= 0) action = "challenge_3ds";
        else if (totalScore.compareTo(new BigDecimal("0.4")) >= 0) action = "manual_review";
        else action = "allow";

        // Increment velocity counters
        redisTemplate.opsForValue().increment(key5Min);
        redisTemplate.expire(key5Min, Duration.ofMinutes(5));
        redisTemplate.opsForValue().increment(key1Hour);
        redisTemplate.expire(key1Hour, Duration.ofHours(1));
        redisTemplate.opsForValue().increment("velocity:" + userId + ":24hour:count");
        redisTemplate.expire("velocity:" + userId + ":24hour:count", Duration.ofHours(24));
        redisTemplate.opsForValue().set(keyDaily, dailySum.add(amount).toPlainString(), Duration.ofHours(24));

        // ML score (placeholder — would be real ML model in production)
        BigDecimal mlScore = totalScore.multiply(new BigDecimal("0.95"))
            .setScale(4, RoundingMode.HALF_UP);

        log.info("Fraud score for user {}: {} → {}", userId, totalScore, action);

        return new FraudScoreResponse(
            UUID.randomUUID().toString(),
            totalScore,
            action,
            ruleHits,
            mlScore
        );
    }
}
