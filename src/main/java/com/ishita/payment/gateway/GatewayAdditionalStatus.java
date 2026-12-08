package com.ishita.payment.gateway;

/**
 * Extra detail a provider gives about WHY an invoice has its status.
 *
 * The important one is PAID_LATE: when money arrives after an invoice expired, the provider
 * does NOT mark it settled. The invoice stays EXPIRED with PAID_LATE, and it is up to us to
 * decide whether to accept the payment (within our late-payment window) or refund it.
 */
public enum GatewayAdditionalStatus {
    /** Nothing special. */
    NONE,
    /** The full amount arrived after the invoice expired. Status stays EXPIRED. */
    PAID_LATE,
    /** Less than the full amount arrived. */
    PAID_PARTIAL,
    /** More than the full amount arrived. */
    PAID_OVER,
    /** A store user changed the status by hand in the provider's dashboard. */
    MARKED,
    /** The provider found the payment invalid (e.g. it never confirmed). */
    INVALID
}
