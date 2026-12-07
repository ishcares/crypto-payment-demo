package com.ishita.payment.enums;

import java.util.Set;

/**
 * Lifecycle of an order.
 *
 * <pre>
 *   PENDING ──► PAID      (gateway settled the invoice)
 *   PENDING ──► EXPIRED   (customer did not pay in time)
 *   PENDING ──► FAILED    (gateway marked the invoice invalid)
 *   EXPIRED ──► PAID      (late payment: the money arrived after expiry, we accept it)
 * </pre>
 *
 * PAID and FAILED are terminal: nothing may move an order out of them.
 */
public enum OrderStatus {
    PENDING,
    PAID,
    EXPIRED,
    FAILED;

    public Set<OrderStatus> allowedNextStatuses() {
        return switch (this) {
            case PENDING -> Set.of(PAID, EXPIRED, FAILED);
            // BTCPay can settle an invoice paid after expiry. Refusing would mean the merchant
            // holds money for an order the system calls EXPIRED, so we accept it.
            case EXPIRED -> Set.of(PAID);
            case PAID, FAILED -> Set.of();
        };
    }

    public boolean canTransitionTo(OrderStatus target) {
        return allowedNextStatuses().contains(target);
    }

    public boolean isTerminal() {
        return allowedNextStatuses().isEmpty();
    }
}
