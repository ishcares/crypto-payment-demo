package com.ishita.payment.gateway.btcpay;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The part of a BTCPay webhook message we read. Only read AFTER its signature was checked.
 *
 * We use it to know WHICH invoice to look at, never to decide what happened to it: the invoice's
 * real state is always asked from BTCPay itself.
 *
 * @param deliveryId         id of this sending attempt; a resend gets a new one
 * @param originalDeliveryId on a resend, the id of the first attempt
 * @param isRedelivery       true if this is a resend
 * @param type               what happened, e.g. "InvoiceSettled"
 * @param storeId            the BTCPay store the invoice belongs to
 * @param invoiceId          the invoice the event is about
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BtcPayWebhookEvent(
        String deliveryId,
        String originalDeliveryId,
        Boolean isRedelivery,
        String type,
        String storeId,
        String invoiceId) {

    /**
     * One id for the EVENT, the same for every copy of it: the first attempt's id on a resend,
     * otherwise this attempt's own id.
     */
    public String eventId() {
        boolean resend = Boolean.TRUE.equals(isRedelivery);
        return resend && originalDeliveryId != null && !originalDeliveryId.isBlank()
                ? originalDeliveryId
                : deliveryId;
    }
}
