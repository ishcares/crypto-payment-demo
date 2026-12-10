package com.ishita.payment.reconciliation.explain;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.ishita.payment.reconciliation.Finding;

/**
 * Explanations written by code: one fixed text per kind of finding.
 * Always available, always the same, free. Used when the AI is off, down or answers badly.
 */
@Component
public class TemplateExplainer implements FindingExplainer {

    public static final String WRITTEN_BY = "template";

    @Override
    public Optional<Explanation> explain(Finding finding) {
        return Optional.of(switch (finding.type()) {
            case PAID_WITHOUT_PROOF -> new Explanation(
                    "Our records say this order is paid, but BTCPay has no confirmed full payment behind it. "
                            + "Either the customer got the order without paying, or our records were changed by mistake.",
                    "Compare the order's invoices in BTCPay with our records. Deliver nothing more for this order "
                            + "until a person has checked.",
                    WRITTEN_BY);
            case MISSED_PAYMENT -> new Explanation(
                    "BTCPay received money for this invoice, but our app never recorded it: the order was not "
                            + "marked paid and no refund was opened. Usually a webhook from BTCPay was lost.",
                    "Check the invoice in BTCPay, then press Redeliver on its webhook so the app processes it.",
                    WRITTEN_BY);
            case OLD_OPEN_REFUND -> new Explanation(
                    "A customer is owed a refund that has been waiting longer than the reminder time.",
                    "Send the refund to the customer from BTCPay, then record it as done.",
                    WRITTEN_BY);
            case ABANDONED_ORDER -> new Explanation(
                    "The customer started to pay, but no money arrived, and the last invoice expired long enough "
                            + "ago that a late payment can no longer be accepted.",
                    "Optionally ask the customer if they still want the order; otherwise it can be cleaned up.",
                    WRITTEN_BY);
        });
    }
}
