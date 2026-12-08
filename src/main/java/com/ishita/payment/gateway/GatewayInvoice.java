package com.ishita.payment.gateway;

import java.time.Instant;
import java.util.Objects;

/**
 * A provider's invoice, translated into our own neutral terms.
 *
 * Each provider names things differently (BTCPay says "Settled", others say "completed" or
 * "confirmed"). Each PaymentGateway implementation translates its provider's answer into this
 * one shape, so the rest of the app only has to understand one vocabulary.
 *
 * @param invoiceId        the provider's id for the invoice
 * @param checkoutLink     URL where the customer pays (QR code, timer ...)
 * @param status           provider status mapped to our neutral enum
 * @param expiresAt        when the provider stops accepting payment on time
 * @param additionalStatus extra detail on WHY the invoice has its status (paid late, paid too
 *                         little, paid too much ...); NONE when there is nothing special
 */
public record GatewayInvoice(String invoiceId, String checkoutLink, GatewayInvoiceStatus status, Instant expiresAt,
                             GatewayAdditionalStatus additionalStatus) {

    public GatewayInvoice {
        additionalStatus = Objects.requireNonNullElse(additionalStatus, GatewayAdditionalStatus.NONE);
    }

    /** An invoice with nothing special about it (the usual case when one is created). */
    public GatewayInvoice(String invoiceId, String checkoutLink, GatewayInvoiceStatus status, Instant expiresAt) {
        this(invoiceId, checkoutLink, status, expiresAt, GatewayAdditionalStatus.NONE);
    }
}
