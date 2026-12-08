package com.ishita.payment.gateway;

import java.time.Instant;

/**
 * One payment the customer sent towards an invoice (an invoice can receive several).
 *
 * @param paymentId  the provider's id for this payment
 * @param receivedAt when the provider first SAW the payment, not when it was confirmed.
 *                   The late-payment window is measured with this time, because confirmation
 *                   speed depends on the network, not on the customer.
 * @param status     whether the payment is confirmed yet
 */
public record GatewayPayment(String paymentId, Instant receivedAt, GatewayPaymentStatus status) {
}
