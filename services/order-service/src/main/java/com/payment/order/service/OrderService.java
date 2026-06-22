package com.payment.order.service;

import com.payment.common.dto.CreateOrderRequest;
import com.payment.common.dto.OrderResponse;
import com.payment.order.entity.Order;
import com.payment.order.entity.OrderItem;
import com.payment.order.entity.OrderStatusHistory;
import com.payment.order.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class OrderService {

    private final OrderRepository orderRepository;

    public OrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request, UUID userId) {
        Order order = new Order();
        order.setUserId(userId);
        order.setOrderNumber(generateOrderNumber());
        order.setSubtotal(request.subtotal());
        order.setTotal(request.total());
        order.setCurrency(request.currency() != null ? request.currency() : "USD");
        order.setDeviceFingerprint(request.deviceFingerprint());
        order.setStatus("pending");

        if (request.items() != null) {
            for (var itemDto : request.items()) {
                OrderItem item = new OrderItem();
                item.setProductId(itemDto.productId());
                item.setProductName(itemDto.productName());
                item.setQuantity(itemDto.quantity());
                item.setUnitPrice(itemDto.unitPrice());
                item.setTotalPrice(itemDto.unitPrice().multiply(BigDecimal.valueOf(itemDto.quantity())));
                order.addItem(item);
            }
        }

        order.getStatusHistory().add(new OrderStatusHistory(order, null, "pending"));

        order = orderRepository.save(order);
        return toResponse(order);
    }

    public List<OrderResponse> listOrders(UUID userId) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    public OrderResponse getOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new com.payment.common.exception.ResourceNotFoundException("Order not found"));
        return toResponse(order);
    }

    private String generateOrderNumber() {
        String date = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        int seq = ThreadLocalRandom.current().nextInt(1000, 9999);
        return "ORD-" + date + "-" + seq;
    }

    private OrderResponse toResponse(Order order) {
        return new OrderResponse(
            order.getId().toString(),
            order.getOrderNumber(),
            order.getUserId() != null ? order.getUserId().toString() : null,
            order.getSubtotal(), order.getTax(), order.getShippingCost(), order.getDiscount(),
            order.getTotal(), order.getCurrency(),
            order.getStatus(), order.getFraudAction(), order.getThreeDsStatus(),
            order.getItems().stream().map(i -> new OrderResponse.OrderItemDto(
                i.getProductId(), i.getProductName(), i.getQuantity(), i.getUnitPrice(), i.getTotalPrice()
            )).toList(),
            order.getCreatedAt()
        );
    }
}
