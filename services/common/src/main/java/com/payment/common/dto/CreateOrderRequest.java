package com.payment.common.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.List;

public record CreateOrderRequest(
    @Positive BigDecimal subtotal,
    @Positive BigDecimal total,
    String currency,
    @NotBlank String deviceFingerprint,
    List<OrderItemDto> items
) {
    public record OrderItemDto(
        @NotBlank String productId,
        @NotBlank String productName,
        @Positive int quantity,
        @Positive BigDecimal unitPrice
    ) {}
}
