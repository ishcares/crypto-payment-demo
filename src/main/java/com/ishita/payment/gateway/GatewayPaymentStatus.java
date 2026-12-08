package com.ishita.payment.gateway;

/** State of one payment. Only SETTLED means the money is really there. */
public enum GatewayPaymentStatus {
    /** Seen on the network, not confirmed yet. Not money yet! */
    PROCESSING,
    /** Confirmed. */
    SETTLED,
    /** Will never count (e.g. replaced or double-spent). */
    INVALID
}
