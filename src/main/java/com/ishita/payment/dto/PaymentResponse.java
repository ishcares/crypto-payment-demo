package com.ishita.payment.dto;

import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the customer's frontend gets back from POST /api/orders/{orderId}/payment:
 * everything it needs to send the customer to the payment page and show a countdown.
 */
public record PaymentResponse(
        UUID orderId,
        String provider,
        String invoiceId,
        String checkoutLink,
        GatewayInvoiceStatus status,
        BigDecimal amount,
        String currency,
        Instant expiresAt
) {

    public static PaymentResponse from(UUID orderId, PaymentInvoice invoice) {
        return new PaymentResponse(
                orderId,
                invoice.getProvider(),
                invoice.getProviderInvoiceId(),
                invoice.getCheckoutLink(),
                invoice.getStatus(),
                invoice.getAmount(),
                invoice.getCurrency(),
                invoice.getExpiresAt());
    }
}
