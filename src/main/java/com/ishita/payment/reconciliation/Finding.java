package com.ishita.payment.reconciliation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.ishita.payment.reconciliation.explain.Explanation;

/**
 * One mismatch between our records and BTCPay's.
 *
 * @param type      what kind of mismatch
 * @param severity  how urgent (fixed per type)
 * @param orderId   the order it is about
 * @param invoiceId BTCPay's invoice id, or null if the problem has no invoice (e.g. a PAID order with none)
 * @param summary   one plain sentence, written by code (exact and repeatable)
 * @param facts     the raw values behind the finding (our status, BTCPay's status, ages...),
 *                  so a person can check it without trusting the summary
 * @param explanation plain-English explanation for the store owner (AI or template), or null if
 *                  not added yet. Display only: never used to decide anything
 */
public record Finding(FindingType type, FindingType.Severity severity, UUID orderId, String invoiceId,
                      String summary, Map<String, String> facts, Explanation explanation) {

    public Finding {
        facts = Collections.unmodifiableMap(new LinkedHashMap<>(facts)); // keeps the order facts were added in
    }

    static Finding of(FindingType type, UUID orderId, String invoiceId, String summary,
                      Map<String, String> facts) {
        return new Finding(type, type.severity(), orderId, invoiceId, summary, facts, null);
    }

    /** The same finding with an explanation added. Everything else stays exactly as the code found it. */
    public Finding withExplanation(Explanation explanation) {
        return new Finding(type, severity, orderId, invoiceId, summary, facts, explanation);
    }
}
