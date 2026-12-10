package com.ishita.payment.reconciliation;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The result of one reconciliation run.
 *
 * @param checkedAt       when the run happened
 * @param checkedSince    only orders and invoices created after this were checked
 * @param ordersChecked   how many orders were looked at
 * @param invoicesChecked how many invoices BTCPay was asked about
 * @param findings        mismatches, most serious first
 * @param notChecked      things the run could NOT check (e.g. BTCPay didn't answer for an invoice).
 *                        Never hidden: "no findings" only means "all clear" when this is empty.
 */
public record ReconciliationReport(Instant checkedAt, Instant checkedSince, int ordersChecked,
                                   int invoicesChecked, List<Finding> findings, List<String> notChecked) {

    public ReconciliationReport {
        findings = List.copyOf(findings);
        notChecked = List.copyOf(notChecked);
    }

    /** The same report with these findings (e.g. after explanations were added). */
    public ReconciliationReport withFindings(List<Finding> newFindings) {
        return new ReconciliationReport(checkedAt, checkedSince, ordersChecked, invoicesChecked, newFindings, notChecked);
    }

    /** True only when everything was checked and nothing was wrong. */
    @JsonProperty("allClear") // a method, not a field, so it must be asked for explicitly in the JSON
    public boolean allClear() {
        return findings.isEmpty() && notChecked.isEmpty();
    }
}
