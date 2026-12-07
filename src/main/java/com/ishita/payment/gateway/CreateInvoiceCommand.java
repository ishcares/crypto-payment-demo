package com.ishita.payment.gateway;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Everything a provider needs to create an invoice.
 *
 * Why not just pass the Order entity? The gateway layer shouldn't know about our database
 * classes. Passing only the values it needs keeps the two sides independent: we can change
 * Order without touching any gateway code.
 *
 * @param orderId     our order id; sent to the provider so its webhooks can tell us which order
 * @param amount      price in the order's fiat currency (the provider converts it to BTC)
 * @param currency    ISO code, e.g. "USD"
 * @param description shown to the customer on the checkout page
 */
public record CreateInvoiceCommand(UUID orderId, BigDecimal amount, String currency, String description) {
}
