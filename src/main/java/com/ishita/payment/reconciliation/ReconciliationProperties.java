package com.ishita.payment.reconciliation;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed view of the "reconciliation.*" settings in application.properties.
 *
 * @param lookback            only orders and invoices created within this long are checked,
 *                            so each run asks BTCPay a bounded number of questions
 * @param refundReminderAfter an open refund older than this is flagged
 * @param abandonedAfterExpiry a PENDING order with no payment is flagged as abandoned this long
 *                             after its last invoice expired. Each store picks its own; the
 *                             default is the 60-min late-payment window + a 15-min buffer
 */
@ConfigurationProperties(prefix = "reconciliation")
public record ReconciliationProperties(Duration lookback, Duration refundReminderAfter,
                                       Duration abandonedAfterExpiry) {

    public ReconciliationProperties {
        lookback = lookback == null ? Duration.ofDays(30) : lookback;
        refundReminderAfter = refundReminderAfter == null ? Duration.ofDays(3) : refundReminderAfter;
        abandonedAfterExpiry = abandonedAfterExpiry == null ? Duration.ofMinutes(75) : abandonedAfterExpiry;
    }
}
