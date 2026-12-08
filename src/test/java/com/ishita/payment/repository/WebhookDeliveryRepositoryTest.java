package com.ishita.payment.repository;

import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.WebhookDelivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the webhook_deliveries table against a real PostgreSQL.
 *
 * Each row is a receipt: "the gateway told us event E about invoice I, and this is what we did".
 * The most important rule, "the same event is never handled twice", is a UNIQUE constraint in the
 * database, so only a real database can prove it.
 *
 * "Event id" vs "delivery id": a delivery is one attempt to send a message. When BTCPay resends
 * the same event, the new attempt gets a new delivery id but keeps the first one as its
 * "original delivery id". We store that original id as the event id, so every copy of one event
 * shares one event id.
 */
class WebhookDeliveryRepositoryTest extends AbstractIntegrationTest {

    @Autowired
    private WebhookDeliveryRepository deliveryRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanDatabase() {
        deliveryRepository.deleteAll();
    }

    private static WebhookDelivery delivery(String eventId, String deliveryId, String invoiceId, String type) {
        return WebhookDelivery.record("BTCPAY", eventId, deliveryId, invoiceId, type, "ORDER_PAID");
    }

    @Test
    void savesEveryField() {
        WebhookDelivery saved = deliveryRepository.saveAndFlush(
                delivery("EVT-1", "DLV-1", "INV-77", "InvoiceSettled"));

        WebhookDelivery loaded = deliveryRepository.findById(saved.getId()).orElseThrow();
        assertEquals("BTCPAY", loaded.getProvider());
        assertEquals("EVT-1", loaded.getEventId());
        assertEquals("DLV-1", loaded.getDeliveryId());
        assertEquals("INV-77", loaded.getProviderInvoiceId());
        assertEquals("InvoiceSettled", loaded.getEventType());
        assertEquals("ORDER_PAID", loaded.getResult());
        assertNotNull(loaded.getReceivedAt(), "the time we received it is filled in automatically");
    }

    @Test
    void theSameEventCannotBeStoredTwice() {
        deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-1", "INV-77", "InvoiceSettled"));

        // A resend of the same event: new delivery id, same event id. The database refuses it,
        // even if two copies arrive at the same moment and both passed our "seen it?" check.
        assertThrows(DataIntegrityViolationException.class, () ->
                deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-2", "INV-77", "InvoiceSettled")));
    }

    @Test
    void theSameEventIdFromAnotherGatewayIsADifferentEvent() {
        deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-1", "INV-77", "InvoiceSettled"));

        WebhookDelivery otherGateway =
                WebhookDelivery.record("OTHER", "EVT-1", "DLV-1", "INV-77", "InvoiceSettled", "ORDER_PAID");

        // Two gateways can use the same id by coincidence; the unique rule is per gateway.
        deliveryRepository.saveAndFlush(otherGateway);
        assertEquals(2, deliveryRepository.count());
    }

    @Test
    void canAskWhetherAnEventWasAlreadyHandled() {
        deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-1", "INV-77", "InvoiceSettled"));

        assertTrue(deliveryRepository.existsByProviderAndEventId("BTCPAY", "EVT-1"));
        assertFalse(deliveryRepository.existsByProviderAndEventId("BTCPAY", "EVT-2"));
        assertFalse(deliveryRepository.existsByProviderAndEventId("OTHER", "EVT-1"));
    }

    @Test
    void oneInvoiceCanHaveManyDifferentEvents() {
        // A normal payment: BTCPay sends several different events about the same invoice.
        deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-1", "INV-77", "InvoiceReceivedPayment"));
        deliveryRepository.saveAndFlush(delivery("EVT-2", "DLV-2", "INV-77", "InvoiceProcessing"));
        deliveryRepository.saveAndFlush(delivery("EVT-3", "DLV-3", "INV-77", "InvoiceSettled"));
        deliveryRepository.saveAndFlush(delivery("EVT-4", "DLV-4", "INV-99", "InvoiceExpired"));

        // "Everything the gateway told us about INV-77": used to answer "why is this order not paid?"
        List<WebhookDelivery> history =
                deliveryRepository.findByProviderAndProviderInvoiceIdOrderByReceivedAtAsc("BTCPAY", "INV-77");

        assertEquals(3, history.size(), "only INV-77's events, not INV-99's");
        assertTrue(history.stream().map(WebhookDelivery::getEventType).toList()
                .containsAll(List.of("InvoiceReceivedPayment", "InvoiceProcessing", "InvoiceSettled")));
    }

    @Test
    void ifProcessingFailsTheReceiptIsNotKept() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // The receipt is saved in the SAME transaction as the order update. If anything fails
        // afterwards, both are undone together, so the event is NOT marked as handled and the
        // gateway's resend will be processed properly. Saving the receipt first, on its own,
        // would make every resend look like a duplicate and the payment would be lost.
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            deliveryRepository.saveAndFlush(delivery("EVT-1", "DLV-1", "INV-77", "InvoiceSettled"));
            throw new IllegalStateException("updating the order failed");
        }));

        assertFalse(deliveryRepository.existsByProviderAndEventId("BTCPAY", "EVT-1"),
                "rolled back: the resend will be handled");
    }

    @Test
    void requiredFieldsCannotBeMissing() {
        assertThrows(NullPointerException.class, () ->
                WebhookDelivery.record("BTCPAY", null, "DLV-1", "INV-77", "InvoiceSettled", "ORDER_PAID"));
        assertThrows(NullPointerException.class, () ->
                WebhookDelivery.record("BTCPAY", "EVT-1", "DLV-1", "INV-77", "InvoiceSettled", null));
    }
}
