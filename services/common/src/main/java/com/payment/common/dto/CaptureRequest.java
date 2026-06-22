package com.payment.common.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record CaptureRequest(
    @NotBlank String orderId,
    @NotBlank String ephemeralToken,
    @Positive BigDecimal amount,
    String currency,
    String threeDsResultCavv,
    String threeDsResultEci
) {}
