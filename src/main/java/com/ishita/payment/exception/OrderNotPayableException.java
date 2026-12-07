package com.ishita.payment.exception;

import com.ishita.payment.enums.OrderStatus;

import java.util.UUID;

/** Only PENDING orders can get an invoice. Becomes HTTP 409 Conflict. */
public class OrderNotPayableException extends RuntimeException {

    public OrderNotPayableException(UUID orderId, OrderStatus status) {
        super("Order " + orderId + " is " + status + " and cannot be paid");
    }
}
