package com.ishita.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Set;

/**
 * Typed view of the "payment.*" settings in application.properties.
 *
 * @param allowedCurrencies  fiat currencies an order may be priced in
 * @param invoiceReuseMargin an unpaid invoice is only handed out again if it has
 *                           MORE than this much time left; otherwise a fresh invoice is created,
 *                           because the customer wouldn't have time to pay it
 */
@ConfigurationProperties(prefix = "payment")
public record PaymentProperties(Set<String> allowedCurrencies, Duration invoiceReuseMargin) {

    public PaymentProperties {
        allowedCurrencies = allowedCurrencies == null ? Set.of() : Set.copyOf(allowedCurrencies);
        invoiceReuseMargin = invoiceReuseMargin == null ? Duration.ofMinutes(2) : invoiceReuseMargin;
    }
}
