package com.ishita.payment.repository;

import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the V2 table against a real PostgreSQL: the relationship, the unique rule
 * and the delete protection all live in the database, so only a real database can test them.
 */
class PaymentInvoiceRepositoryTest extends AbstractIntegrationTest {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentInvoiceRepository invoiceRepository;

    @BeforeEach
    void cleanDatabase() {
        // Children first: the foreign key forbids deleting orders that still have invoices.
        invoiceRepository.deleteAll();
        orderRepository.deleteAll();
    }

    private Order savedOrder() {
        return orderRepository.save(new Order("Pro plan", new BigDecimal("49.99"), "USD"));
    }

    private static GatewayInvoice gatewayInvoice(String invoiceId) {
        return new GatewayInvoice(invoiceId, "https://btcpay.example/i/" + invoiceId,
                GatewayInvoiceStatus.NEW, Instant.now().plus(15, ChronoUnit.MINUTES));
    }

    @Test
    void oneOrderCanHaveManyInvoices() {
        Order order = savedOrder();

        // First invoice expires, customer retries: a second invoice for the same order.
        invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1")));
        invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-2")));

        List<PaymentInvoice> invoices = invoiceRepository.findByOrder_IdOrderByCreatedAtDesc(order.getId());
        assertEquals(2, invoices.size(), "both invoices are kept, none overwritten");
        assertEquals("INV-2", invoices.get(0).getProviderInvoiceId(), "newest first");
    }

    @Test
    void invoiceCopiesAmountAndCurrencyFromOrder() {
        Order order = savedOrder();
        PaymentInvoice saved = invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1")));

        assertEquals(0, new BigDecimal("49.99").compareTo(saved.getAmount()));
        assertEquals("USD", saved.getCurrency());
        assertEquals(GatewayInvoiceStatus.NEW, saved.getStatus());
    }

    @Test
    void webhookLookupFindsInvoiceByProviderAndId() {
        Order order = savedOrder();
        invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1")));

        assertTrue(invoiceRepository.findByProviderAndProviderInvoiceId("BTCPAY", "INV-1").isPresent());
        assertTrue(invoiceRepository.findByProviderAndProviderInvoiceId("BTCPAY", "UNKNOWN").isEmpty());
        assertTrue(invoiceRepository.findByProviderAndProviderInvoiceId("OTHER", "INV-1").isEmpty(),
                "same id at a different provider is a different invoice");
    }

    @Test
    void sameProviderInvoiceIdCannotBeStoredTwice() {
        Order order = savedOrder();
        invoiceRepository.saveAndFlush(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1")));

        // The UNIQUE constraint in V2 rejects it, so one webhook can never match two rows.
        assertThrows(DataIntegrityViolationException.class, () ->
                invoiceRepository.saveAndFlush(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1"))));
    }

    @Test
    void orderWithInvoicesCannotBeDeleted() {
        Order order = savedOrder();
        invoiceRepository.saveAndFlush(PaymentInvoice.create(order, "BTCPAY", gatewayInvoice("INV-1")));

        // ON DELETE RESTRICT: payment history can't vanish by accident.
        assertThrows(DataIntegrityViolationException.class, () -> {
            orderRepository.delete(orderRepository.findById(order.getId()).orElseThrow());
            orderRepository.flush();
        });
    }

    @Test
    void invoiceForUnknownOrderIsRejected() {
        Order ghost = new Order("Ghost", new BigDecimal("1.00"), "USD");
        org.springframework.test.util.ReflectionTestUtils.setField(ghost, "id", UUID.randomUUID());

        // The foreign key refuses an invoice pointing at an order that doesn't exist.
        assertThrows(Exception.class, () ->
                invoiceRepository.saveAndFlush(PaymentInvoice.create(ghost, "BTCPAY", gatewayInvoice("INV-X"))));
    }
}
