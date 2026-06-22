package com.payment.common.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record CaptureResponse(
    String transactionId,
    String pspTransactionId,
    String status,
    BigDecimal amount,
    String currency,
    String signedReceiptJws,
    Instant capturedAt
) {}
