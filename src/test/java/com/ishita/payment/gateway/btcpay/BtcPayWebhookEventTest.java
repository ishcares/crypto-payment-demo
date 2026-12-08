package com.ishita.payment.gateway.btcpay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The event id rule: every copy of one event must share one id, so a resend is recognised.
 * A resend has a NEW deliveryId but points back to the first one with originalDeliveryId.
 */
class BtcPayWebhookEventTest {

    private static BtcPayWebhookEvent event(String deliveryId, String originalDeliveryId, Boolean isRedelivery) {
        return new BtcPayWebhookEvent(deliveryId, originalDeliveryId, isRedelivery, "InvoiceSettled", "S", "INV-1");
    }

    @Test
    void firstSendingUsesItsOwnDeliveryId() {
        assertEquals("AAA", event("AAA", null, false).eventId());
    }

    @Test
    void resendUsesTheOriginalDeliveryId() {
        assertEquals("AAA", event("BBB", "AAA", true).eventId());
        assertEquals("AAA", event("CCC", "AAA", true).eventId());
    }

    @Test
    void originalIdIsOnlyTrustedOnAResend() {
        // Not marked as a resend: its own id counts, whatever else the message says.
        assertEquals("BBB", event("BBB", "AAA", false).eventId());
        assertEquals("BBB", event("BBB", "AAA", null).eventId());
    }

    @Test
    void resendWithoutOriginalIdFallsBackToItsOwnId() {
        assertEquals("BBB", event("BBB", null, true).eventId());
        assertEquals("BBB", event("BBB", " ", true).eventId());
    }
}
