package com.ishita.payment.enums;

/** Why money has to go back to the customer. */
public enum RefundReason {
    /** Paid after the invoice expired AND after our late-payment window. */
    LATE_AFTER_WINDOW,
    /** The order was already paid through another invoice. */
    PAID_TWICE,
    /** Delivered, but the customer sent more than the price: the extra goes back. */
    OVERPAID,
    /** The invoice expired with only part of the price paid: nothing delivered, money goes back. */
    UNDERPAID,
    /** Money arrived for an order that can no longer be paid (e.g. FAILED). */
    ORDER_NOT_PAYABLE
}
