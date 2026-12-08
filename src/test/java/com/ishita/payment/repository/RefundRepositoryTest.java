package com.ishita.payment.repository;

import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.entity.Refund;
import com.ishita.payment.enums.RefundReason;
import com.ishita.payment.enums.RefundStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The refunds table against a real PostgreSQL: the store owner's "money to send back" list. */
class RefundRepositoryTest extends AbstractIntegrationTest {

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private PaymentInvoiceRepository invoiceRepository;
    @Autowired
    private RefundRepository refundRepository;

    // Also after each test: other test classes share this database and delete invoices and
    // orders, which the database refuses while refunds still point at them.
    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        refundRepository.deleteAll();
        invoiceRepository.deleteAll();
        orderRepository.deleteAll();
    }

    private PaymentInvoice savedInvoice(String invoiceId) {
        Order order = orderRepository.save(new Order("Pro plan", new BigDecimal("49.99"), "USD"));
        return invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY",
                new GatewayInvoice(invoiceId, "https://btcpay.test/i/" + invoiceId,
                        GatewayInvoiceStatus.EXPIRED, Instant.now())));
    }

    @Test
    void aNewRefundStartsOpenAndKeepsOrderAndInvoice() {
        PaymentInvoice invoice = savedInvoice("INV-1");

        Refund saved = refundRepository.saveAndFlush(Refund.open(invoice, RefundReason.LATE_AFTER_WINDOW));

        Refund loaded = refundRepository.findById(saved.getId()).orElseThrow();
        assertEquals(RefundStatus.OPEN, loaded.getStatus());
        assertEquals(RefundReason.LATE_AFTER_WINDOW, loaded.getReason());
        assertEquals(1, refundRepository.findByOrder_IdOrderByCreatedAtAsc(invoice.getOrder().getId()).size());
    }

    @Test
    void oneInvoiceCanNeedRefundsForDifferentReasons() {
        PaymentInvoice invoice = savedInvoice("INV-1");
        refundRepository.saveAndFlush(Refund.open(invoice, RefundReason.PAID_TWICE));
        refundRepository.saveAndFlush(Refund.open(invoice, RefundReason.OVERPAID));

        assertEquals(2, refundRepository.count());
    }

    @Test
    void theSameRefundCaseCannotBeRecordedTwice() {
        PaymentInvoice invoice = savedInvoice("INV-1");
        refundRepository.saveAndFlush(Refund.open(invoice, RefundReason.PAID_TWICE));

        // Even if the same news reaches us twice, the customer is refunded once.
        assertThrows(DataIntegrityViolationException.class, () ->
                refundRepository.saveAndFlush(Refund.open(invoice, RefundReason.PAID_TWICE)));
    }

    @Test
    void theToDoListShowsOnlyOpenRefunds() {
        Refund done = refundRepository.saveAndFlush(Refund.open(savedInvoice("INV-1"), RefundReason.OVERPAID));
        refundRepository.saveAndFlush(Refund.open(savedInvoice("INV-2"), RefundReason.UNDERPAID));

        assertTrue(done.markDone());
        assertFalse(done.markDone(), "marking it done twice changes nothing");
        refundRepository.saveAndFlush(done);

        List<Refund> open = refundRepository.findByStatusOrderByCreatedAtAsc(RefundStatus.OPEN);
        assertEquals(1, open.size());
        assertEquals(RefundReason.UNDERPAID, open.get(0).getReason());
    }
}
