package com.payment.common.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record OrderResponse(
    String orderId,
    String orderNumber,
    String userId,
    BigDecimal subtotal,
    BigDecimal tax,
    BigDecimal shippingCost,
    BigDecimal discount,
    BigDecimal total,
    String currency,
    String status,
    String fraudAction,
    String threeDsStatus,
    List<OrderItemDto> items,
    Instant createdAt
) {
    public record OrderItemDto(
        String productId,
        String productName,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal totalPrice
    ) {}
}
