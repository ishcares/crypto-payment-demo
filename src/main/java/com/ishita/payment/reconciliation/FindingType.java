package com.ishita.payment.reconciliation;

/**
 * The kinds of mismatch the reconciliation check looks for, most serious first.
 * Every finding is only a flag for a person: nothing is changed automatically.
 */
public enum FindingType {

    /**
     * Our order says PAID, but BTCPay shows no confirmed payment for any of its invoices.
     * Could be a bug, or someone changing the database by hand. The most serious case:
     * goods may have been delivered for free.
     */
    PAID_WITHOUT_PROOF(Severity.CRITICAL),

    /**
     * BTCPay shows confirmed money for an invoice, but our app never recorded it
     * (the order was not marked paid and no refund was opened). Usually a lost webhook:
     * blocked, or BTCPay gave up retrying during a long outage. The customer paid and
     * is still waiting.
     */
    MISSED_PAYMENT(Severity.HIGH),

    /** A "refund needed" case has stayed open longer than the reminder time. */
    OLD_OPEN_REFUND(Severity.MEDIUM),

    /**
     * A PENDING order whose customer clicked Pay, paid nothing, and whose last invoice expired
     * longer ago than the setting. Not a money problem: clean-up, and a chance to remind the customer.
     */
    ABANDONED_ORDER(Severity.LOW);

    private final Severity severity;

    FindingType(Severity severity) {
        this.severity = severity;
    }

    public Severity severity() {
        return severity;
    }

    public enum Severity { CRITICAL, HIGH, MEDIUM, LOW }
}
