package com.payment.common.dto;

import java.math.BigDecimal;

public record FraudScoreRequest(
    String userId,
    String orderId,
    BigDecimal amount,
    String currency,
    String deviceFingerprint,
    String ipAddress
) {}
