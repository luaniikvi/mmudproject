package com.payment.common.dto;

import java.math.BigDecimal;
import java.util.List;

public record FraudScoreResponse(
    String scoreId,
    BigDecimal overallScore,
    String action,
    List<RuleHit> ruleHits,
    BigDecimal mlScore
) {
    public record RuleHit(
        String ruleId,
        String ruleName,
        BigDecimal score,
        String reason
    ) {}
}
