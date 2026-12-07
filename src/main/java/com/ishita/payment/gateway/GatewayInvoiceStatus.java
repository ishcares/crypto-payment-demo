package com.ishita.payment.gateway;

/**
 * Invoice states every provider can be translated into.
 *
 * Note the difference between PROCESSING and SETTLED:
 * PROCESSING means the customer's payment has been SEEN but not yet confirmed on the blockchain.
 * We must never deliver on PROCESSING; only SETTLED means the money is really there.
 */
public enum GatewayInvoiceStatus {
    /** Created, waiting for the customer to pay. */
    NEW,
    /** Payment seen on the network, waiting for confirmations. Not money yet! */
    PROCESSING,
    /** Fully paid and confirmed. The only state that means "money received". */
    SETTLED,
    /** Timer ran out before full payment. */
    EXPIRED,
    /** Provider rejected it (e.g. payment never confirmed, or marked invalid). */
    INVALID
}
