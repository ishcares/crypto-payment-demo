package com.ishita.payment.service;

import com.ishita.payment.config.PaymentProperties;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.exception.OrderNotFoundException;
import com.ishita.payment.exception.OrderNotPayableException;
import com.ishita.payment.gateway.CreateInvoiceCommand;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.gateway.PaymentGateway;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.service.PaymentService.PaymentRequestResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The payment rules with everything else mocked: no database, no BTCPay.
 * A FIXED clock makes the "expires within 2 minutes" rule exact and repeatable.
 */
@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Duration MARGIN = Duration.ofMinutes(2);

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private PaymentInvoiceRepository invoiceRepository;
    @Mock
    private PaymentGateway gateway;

    private PaymentService paymentService;
    private Order order;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(orderRepository, invoiceRepository, gateway,
                new PaymentProperties(Set.of("USD"), MARGIN, null), Clock.fixed(NOW, ZoneOffset.UTC));

        order = new Order("Pro plan", new BigDecimal("49.99"), "USD");
        orderId = UUID.randomUUID();
        ReflectionTestUtils.setField(order, "id", orderId);
    }

    // ---- helpers -----------------------------------------------------------------------------

    private void orderExists() {
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
    }

    private void newestInvoiceIs(GatewayInvoiceStatus status, Instant expiresAt) {
        PaymentInvoice existing = PaymentInvoice.create(order, "BTCPAY",
                new GatewayInvoice("OLD-INV", "https://btcpay.test/i/OLD-INV", status, expiresAt));
        when(invoiceRepository.findFirstByOrder_IdOrderByCreatedAtDesc(orderId)).thenReturn(Optional.of(existing));
    }

    private void noInvoiceYet() {
        when(invoiceRepository.findFirstByOrder_IdOrderByCreatedAtDesc(orderId)).thenReturn(Optional.empty());
    }

    private void gatewayCreatesInvoice() {
        when(gateway.createInvoice(any())).thenReturn(new GatewayInvoice("NEW-INV", "https://btcpay.test/i/NEW-INV",
                GatewayInvoiceStatus.NEW, NOW.plus(Duration.ofMinutes(15))));
        when(gateway.name()).thenReturn("BTCPAY");
        when(invoiceRepository.save(any(PaymentInvoice.class))).thenAnswer(call -> call.getArgument(0));
    }

    private void assertNewInvoiceCreated(PaymentRequestResult result) {
        assertTrue(result.created());
        assertEquals("NEW-INV", result.invoice().getProviderInvoiceId());
    }

    private void assertReused(PaymentRequestResult result) {
        assertFalse(result.created());
        assertEquals("OLD-INV", result.invoice().getProviderInvoiceId());
        verify(gateway, never()).createInvoice(any());
        verify(invoiceRepository, never()).save(any());
    }

    // ---- First invoice -----------------------------------------------------------------------

    @Test
    void createsInvoiceWhenOrderHasNone() {
        orderExists();
        noInvoiceYet();
        gatewayCreatesInvoice();

        PaymentRequestResult result = paymentService.requestPayment(orderId);

        assertNewInvoiceCreated(result);
        assertSame(order, result.invoice().getOrder());
        assertEquals("BTCPAY", result.invoice().getProvider());

        // The gateway got exactly the order's values.
        ArgumentCaptor<CreateInvoiceCommand> command = ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(gateway).createInvoice(command.capture());
        assertEquals(orderId, command.getValue().orderId());
        assertEquals(new BigDecimal("49.99"), command.getValue().amount());
        assertEquals("USD", command.getValue().currency());
        assertEquals("Pro plan", command.getValue().description());
    }

    // ---- Reuse rules -------------------------------------------------------------------------

    @Test
    void reusesNewInvoiceWithEnoughTimeLeft() {
        orderExists();
        newestInvoiceIs(GatewayInvoiceStatus.NEW, NOW.plus(Duration.ofMinutes(10)));

        assertReused(paymentService.requestPayment(orderId));
    }

    @Test
    void createsFreshInvoiceWhenNewOneIsAboutToExpire() {
        orderExists();
        newestInvoiceIs(GatewayInvoiceStatus.NEW, NOW.plus(Duration.ofMinutes(1))); // < 2 min left
        gatewayCreatesInvoice();

        assertNewInvoiceCreated(paymentService.requestPayment(orderId));
    }

    @Test
    void exactlyTheMarginLeftIsNotEnough() {
        orderExists();
        newestInvoiceIs(GatewayInvoiceStatus.NEW, NOW.plus(MARGIN)); // exactly 2 min left
        gatewayCreatesInvoice();

        assertNewInvoiceCreated(paymentService.requestPayment(orderId));
    }

    @ParameterizedTest
    @EnumSource(value = GatewayInvoiceStatus.class, names = {"PROCESSING", "SETTLED"})
    void neverCreatesSecondInvoiceWhenMoneyIsOnItsWayOrArrived(GatewayInvoiceStatus status) {
        orderExists();
        // Even with the timer long gone: the customer already paid this invoice.
        newestInvoiceIs(status, NOW.minus(Duration.ofMinutes(30)));

        assertReused(paymentService.requestPayment(orderId));
    }

    @ParameterizedTest
    @EnumSource(value = GatewayInvoiceStatus.class, names = {"EXPIRED", "INVALID"})
    void createsNewInvoiceAfterExpiredOrInvalidOne(GatewayInvoiceStatus status) {
        orderExists();
        newestInvoiceIs(status, NOW.minus(Duration.ofMinutes(5)));
        gatewayCreatesInvoice();

        // The retry happens on the SAME order, which is still PENDING.
        assertNewInvoiceCreated(paymentService.requestPayment(orderId));
    }

    // ---- Only PENDING orders -----------------------------------------------------------------

    @Test
    void paidOrderCannotGetAnInvoice() {
        order.markPaid();
        orderExists();

        assertThrows(OrderNotPayableException.class, () -> paymentService.requestPayment(orderId));
        verify(gateway, never()).createInvoice(any());
    }

    @Test
    void failedOrderCannotGetAnInvoice() {
        order.markFailed();
        orderExists();

        assertThrows(OrderNotPayableException.class, () -> paymentService.requestPayment(orderId));
        verify(gateway, never()).createInvoice(any());
    }

    @Test
    void expiredOrderCannotGetAnInvoice() {
        order.markExpired(); // only the (future) 24 h order timeout does this
        orderExists();

        assertThrows(OrderNotPayableException.class, () -> paymentService.requestPayment(orderId));
        verify(gateway, never()).createInvoice(any());
    }

    @Test
    void unknownOrderIsNotFound() {
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.empty());

        assertThrows(OrderNotFoundException.class, () -> paymentService.requestPayment(orderId));
    }

    // ---- Gateway failure ---------------------------------------------------------------------

    @Test
    void gatewayFailureSavesNothing() {
        orderExists();
        noInvoiceYet();
        when(gateway.createInvoice(any())).thenThrow(new PaymentGatewayException("BTCPay down"));

        assertThrows(PaymentGatewayException.class, () -> paymentService.requestPayment(orderId));
        verify(invoiceRepository, never()).save(any());
    }
}
