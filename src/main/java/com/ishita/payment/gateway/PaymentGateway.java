package com.ishita.payment.gateway;

import java.util.List;

/**
 * The contract every crypto payment provider must fulfil.
 *
 * The rest of the application (PaymentService, controllers) only ever talks to this interface,
 * never to BTCPay directly. Adding another provider later (Coinbase, NOWPayments ...) means
 * writing one new class that implements this interface; nothing else has to change.
 *
 * It also makes testing easy: a test can hand PaymentService a fake gateway.
 */
public interface PaymentGateway {

    /** Short name of the provider, stored next to each invoice (e.g. "BTCPAY"). */
    String name();

    /**
     * Ask the provider to create an invoice the customer can pay.
     *
     * @throws PaymentGatewayException if the provider is unreachable, too slow, or refuses
     */
    GatewayInvoice createInvoice(CreateInvoiceCommand command);

    /**
     * Fetch the provider's current view of an invoice.
     * Used to double-check webhooks: we never trust a webhook's claim alone.
     *
     * @throws PaymentGatewayException if the provider is unreachable, too slow, or refuses
     */
    GatewayInvoice getInvoice(String invoiceId);

    /**
     * Fetch the payments the customer sent towards an invoice, with when each was received and
     * whether it is confirmed. Used to judge late payments against our late-payment window.
     *
     * @throws PaymentGatewayException if the provider is unreachable, too slow, or refuses
     */
    List<GatewayPayment> getPayments(String invoiceId);
}
