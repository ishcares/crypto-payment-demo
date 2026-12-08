package com.ishita.payment.service;

/**
 * What we did with one webhook. Stored on its receipt (webhook_deliveries.result), so anyone
 * can later read what happened and why.
 */
public enum WebhookResult {
    // ---- Order delivered -----------------------------------------------------------------
    /** Money confirmed: the order is now PAID. */
    ORDER_PAID,
    /** Paid after the invoice expired, but within the late-payment window: the order is now PAID. */
    ORDER_PAID_LATE,
    /** PAID, and the customer sent too much: the extra is recorded for refund. */
    ORDER_PAID_OVERPAID,

    // ---- Money recorded for refund ---------------------------------------------------------
    /** Paid after the late-payment window: recorded for refund, order not delivered. */
    REFUND_LATE_AFTER_WINDOW,
    /** The order was already paid through another invoice: recorded for refund. */
    REFUND_PAID_TWICE,
    /** The invoice expired with only part of the price paid: recorded for refund. */
    REFUND_UNDERPAID,
    /** Money arrived for an order that can't be paid any more (e.g. FAILED): recorded for refund. */
    REFUND_ORDER_NOT_PAYABLE,

    // ---- Nothing to change -----------------------------------------------------------------
    /** This invoice's money was already dealt with by an earlier event. */
    ALREADY_HANDLED,
    /** The invoice expired unpaid. The order stays PENDING so the customer can try again. */
    INVOICE_EXPIRED,
    /** The provider marked the invoice invalid (e.g. the payment never confirmed). Order stays PENDING. */
    INVOICE_INVALID,
    /** A payment was seen but isn't confirmed yet. Another event will come when it is. */
    WAITING_FOR_CONFIRMATION,
    /** The invoice is still open (new or processing). */
    NO_CHANGE,
    /** We have no invoice with that id. Logged as a warning for a person to check. */
    UNKNOWN_INVOICE,

    // ---- Not stored as a receipt -----------------------------------------------------------
    /** We already handled this exact event (a resend). */
    DUPLICATE,
    /** An event type we don't act on. */
    IGNORED_EVENT_TYPE,
    /** The event is about another BTCPay store's invoice. */
    OTHER_STORE
}
