package com.ishita.payment.dto;

import com.ishita.payment.entity.Order;
import com.ishita.payment.enums.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the API returns for an order. A separate class from the entity, so:
 *  - internal fields (like the optimistic-lock "version") never leak to clients;
 *  - renaming a database column doesn't silently change the public JSON contract.
 */
public record OrderResponse(
        UUID id,
        String productName,
        BigDecimal amount,
        String currency,
        OrderStatus status,
        Instant createdAt,
        Instant updatedAt
) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getProductName(),
                order.getAmount(),
                order.getCurrency(),
                order.getStatus(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
