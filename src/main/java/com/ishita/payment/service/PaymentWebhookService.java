package com.ishita.payment.service;

import com.ishita.payment.config.PaymentProperties;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.entity.Refund;
import com.ishita.payment.entity.WebhookDelivery;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.enums.RefundReason;
import com.ishita.payment.exception.InvalidWebhookSignatureException;
import com.ishita.payment.exception.MalformedWebhookException;
import com.ishita.payment.gateway.GatewayAdditionalStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayPayment;
import com.ishita.payment.gateway.GatewayPaymentStatus;
import com.ishita.payment.gateway.PaymentGateway;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.gateway.btcpay.BtcPayGateway;
import com.ishita.payment.gateway.btcpay.BtcPayWebhookEvent;
import com.ishita.payment.gateway.btcpay.BtcPayWebhookSignatureVerifier;
import com.ishita.payment.config.BtcPayProperties;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.repository.RefundRepository;
import com.ishita.payment.repository.WebhookDeliveryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Handles one BTCPay webhook: "something happened to invoice X".
 *
 * Steps 1-2 run BEFORE any database work, so fake or useless requests never touch the database.
 * Steps 3-7 run in ONE database transaction.
 *  1. Check the signature on the raw bytes            -> wrong: 401, nothing else happens
 *  2. Read the message; ignore event types and stores we don't act on
 *  3. Lock the invoice's order                         -> events for one order are handled one at a time
 *  4. Skip it if we already handled this event         -> a resend changes nothing
 *  5. Ask BTCPay for the invoice's REAL state          -> the message only tells us WHERE to look
 *  6. Decide: deliver, record a refund, or nothing to do
 *  7. Save a receipt of the event and what we did
 *
 * If anything fails (database, BTCPay unreachable), everything is rolled back, including the
 * receipt, and the controller answers 503 so BTCPay sends the event again later.
 *
 * Money rules:
 *  - Deliver only on confirmed money: BTCPay "Settled", or a late payment whose payments are all
 *    confirmed and that arrived within the late-payment window.
 *  - Never quietly keep money we don't deliver for: record a refund (too late, paid twice,
 *    paid too much, paid too little, order no longer payable).
 *  - Count each invoice's money once (PaymentInvoice.paymentHandled).
 */
@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);

    /** The events we act on. Every other type is answered 200 and ignored. */
    static final Set<String> HANDLED_EVENT_TYPES = Set.of(
            "InvoiceSettled",         // fully paid and confirmed
            "InvoicePaymentSettled",  // one payment confirmed (this is how a LATE payment shows up)
            "InvoiceExpired",         // timer ran out
            "InvoiceInvalid");        // payment failed to confirm, or marked invalid

    private final BtcPayWebhookSignatureVerifier signatureVerifier;
    private final JsonMapper jsonMapper;
    private final BtcPayProperties btcPayProperties;
    private final PaymentProperties paymentProperties;
    private final PaymentGateway paymentGateway;
    private final OrderRepository orderRepository;
    private final PaymentInvoiceRepository invoiceRepository;
    private final RefundRepository refundRepository;
    private final WebhookDeliveryRepository deliveryRepository;
    private final TransactionTemplate transaction;

    public PaymentWebhookService(BtcPayWebhookSignatureVerifier signatureVerifier,
                                 JsonMapper jsonMapper,
                                 BtcPayProperties btcPayProperties,
                                 PaymentProperties paymentProperties,
                                 PaymentGateway paymentGateway,
                                 OrderRepository orderRepository,
                                 PaymentInvoiceRepository invoiceRepository,
                                 RefundRepository refundRepository,
                                 WebhookDeliveryRepository deliveryRepository,
                                 PlatformTransactionManager transactionManager) {
        this.signatureVerifier = signatureVerifier;
        this.jsonMapper = jsonMapper;
        this.btcPayProperties = btcPayProperties;
        this.paymentProperties = paymentProperties;
        this.paymentGateway = paymentGateway;
        this.orderRepository = orderRepository;
        this.invoiceRepository = invoiceRepository;
        this.refundRepository = refundRepository;
        this.deliveryRepository = deliveryRepository;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public WebhookResult handle(byte[] rawBody, String signatureHeader) {
        // 1. Who sent it? Checked on the raw bytes, before reading any JSON.
        if (!signatureVerifier.isValid(rawBody, signatureHeader)) {
            log.warn("Rejected a webhook with a missing or invalid signature");
            throw new InvalidWebhookSignatureException();
        }

        // 2. Read it.
        BtcPayWebhookEvent event = parse(rawBody);
        if (!HANDLED_EVENT_TYPES.contains(event.type())) {
            log.debug("Ignoring webhook event type {}", event.type());
            return WebhookResult.IGNORED_EVENT_TYPE;
        }
        requireText(event.deliveryId(), "deliveryId");
        requireText(event.invoiceId(), "invoiceId");
        if (!btcPayProperties.isConfigured()) {
            // We can't ask BTCPay, so we can't decide anything. 503: BTCPay will send it again.
            throw new PaymentGatewayNotConfiguredException("BTCPay is not configured; cannot verify webhook");
        }
        if (!btcPayProperties.storeId().equals(event.storeId())) {
            log.warn("Ignoring webhook for invoice {} of another store", event.invoiceId());
            return WebhookResult.OTHER_STORE;
        }

        // Steps 3-7: all or nothing. If anything throws, every change and the receipt are undone.
        return transaction.execute(status -> process(event));
    }

    private WebhookResult process(BtcPayWebhookEvent event) {
        String provider = BtcPayGateway.PROVIDER_NAME;
        String eventId = event.eventId();

        // 3. Lock the order first, then read everything else, so we always see fresh data.
        Optional<UUID> orderId = invoiceRepository.findOrderIdByProviderInvoice(provider, event.invoiceId());
        if (orderId.isEmpty()) {
            return unknownInvoice(event, eventId);
        }
        Order order = orderRepository.findByIdForUpdate(orderId.get()).orElseThrow();

        // 4. A resend of an event we already handled: nothing to do.
        if (deliveryRepository.existsByProviderAndEventId(provider, eventId)) {
            log.info("Webhook event {} for invoice {} was already handled", eventId, event.invoiceId());
            return WebhookResult.DUPLICATE;
        }

        PaymentInvoice invoice = invoiceRepository
                .findByProviderAndProviderInvoiceId(provider, event.invoiceId())
                .orElseThrow();

        // 5. Never trust the message: ask BTCPay what really happened.
        GatewayInvoice truth = paymentGateway.getInvoice(event.invoiceId());
        invoice.recordProviderStatus(truth.status());

        // 6. Decide.
        WebhookResult result = decide(order, invoice, truth);

        // 7. Receipt, in the same transaction as the changes above.
        deliveryRepository.saveAndFlush(WebhookDelivery.record(provider, eventId, event.deliveryId(),
                event.invoiceId(), event.type(), result.name()));
        log.info("Webhook {} ({}) for invoice {} of order {}: {}",
                eventId, event.type(), event.invoiceId(), order.getId(), result);
        return result;
    }

    private WebhookResult decide(Order order, PaymentInvoice invoice, GatewayInvoice truth) {
        if (invoice.isPaymentHandled()) {
            return WebhookResult.ALREADY_HANDLED;
        }
        return switch (truth.status()) {
            case SETTLED -> settled(order, invoice, truth);
            case EXPIRED -> expired(order, invoice, truth);
            case INVALID -> WebhookResult.INVOICE_INVALID;
            case PROCESSING -> WebhookResult.WAITING_FOR_CONFIRMATION;
            case NEW -> WebhookResult.NO_CHANGE;
        };
    }

    /** BTCPay confirmed the full amount. */
    private WebhookResult settled(Order order, PaymentInvoice invoice, GatewayInvoice truth) {
        WebhookResult result = deliver(order, invoice, WebhookResult.ORDER_PAID);
        if (result == WebhookResult.ORDER_PAID && truth.additionalStatus() == GatewayAdditionalStatus.PAID_OVER) {
            openRefund(invoice, RefundReason.OVERPAID);
            return WebhookResult.ORDER_PAID_OVERPAID;
        }
        return result;
    }

    /**
     * The invoice expired. Usually that just means "not paid" (the order stays PENDING so the
     * customer can try again). But money may have arrived: too little, or the full amount late.
     */
    private WebhookResult expired(Order order, PaymentInvoice invoice, GatewayInvoice truth) {
        return switch (truth.additionalStatus()) {
            case PAID_LATE -> latePayment(order, invoice, truth);
            case PAID_PARTIAL -> {
                // Only part of the price arrived and the invoice can't be completed on time any
                // more: nothing to deliver, so the money goes back.
                openRefund(invoice, RefundReason.UNDERPAID);
                yield WebhookResult.REFUND_UNDERPAID;
            }
            default -> WebhookResult.INVOICE_EXPIRED;
        };
    }

    /**
     * The full amount arrived after the invoice expired. BTCPay keeps such an invoice EXPIRED
     * (it never becomes SETTLED), so the decision is ours:
     *  - wait until every payment is confirmed (never deliver on unconfirmed money);
     *  - accept if the money was RECEIVED within the late-payment window after expiry;
     *  - otherwise record a refund.
     */
    private WebhookResult latePayment(Order order, PaymentInvoice invoice, GatewayInvoice truth) {
        List<GatewayPayment> payments = paymentGateway.getPayments(truth.invoiceId());
        if (payments.stream().anyMatch(p -> p.status() == GatewayPaymentStatus.PROCESSING)) {
            return WebhookResult.WAITING_FOR_CONFIRMATION;
        }
        Optional<Instant> lastReceived = payments.stream()
                .filter(p -> p.status() == GatewayPaymentStatus.SETTLED)
                .map(GatewayPayment::receivedAt)
                .max(Comparator.naturalOrder());
        if (lastReceived.isEmpty()) {
            // BTCPay says "paid late" but lists no confirmed payment: don't guess, wait for more.
            log.warn("Invoice {} is marked paid late but has no confirmed payment yet", truth.invoiceId());
            return WebhookResult.WAITING_FOR_CONFIRMATION;
        }

        Instant deadline = truth.expiresAt().plus(paymentProperties.latePaymentWindow());
        if (lastReceived.get().isAfter(deadline)) {
            openRefund(invoice, RefundReason.LATE_AFTER_WINDOW);
            return WebhookResult.REFUND_LATE_AFTER_WINDOW;
        }
        return deliver(order, invoice, WebhookResult.ORDER_PAID_LATE);
    }

    /**
     * Confirmed money for this invoice: make the order PAID, unless it can't be.
     *  - already PAID through another invoice -> the customer paid twice: refund this one
     *  - FAILED (can never be paid)           -> refund
     */
    private WebhookResult deliver(Order order, PaymentInvoice invoice, WebhookResult paidResult) {
        if (order.getStatus() == OrderStatus.PAID) {
            openRefund(invoice, RefundReason.PAID_TWICE);
            return WebhookResult.REFUND_PAID_TWICE;
        }
        if (!order.getStatus().canTransitionTo(OrderStatus.PAID)) {
            openRefund(invoice, RefundReason.ORDER_NOT_PAYABLE);
            return WebhookResult.REFUND_ORDER_NOT_PAYABLE;
        }
        order.markPaid();
        invoice.markPaymentHandled();
        return paidResult;
    }

    private void openRefund(PaymentInvoice invoice, RefundReason reason) {
        refundRepository.save(Refund.open(invoice, reason));
        invoice.markPaymentHandled();
        log.warn("Refund needed for invoice {} of order {}: {}",
                invoice.getProviderInvoiceId(), invoice.getOrder().getId(), reason);
    }

    /**
     * Signed by BTCPay, but about an invoice we don't have. Retrying won't help, so we answer 200,
     * keep a receipt, and warn so a person can check.
     */
    private WebhookResult unknownInvoice(BtcPayWebhookEvent event, String eventId) {
        log.warn("Webhook {} ({}) is about invoice {}, which we don't have",
                eventId, event.type(), event.invoiceId());
        if (!deliveryRepository.existsByProviderAndEventId(BtcPayGateway.PROVIDER_NAME, eventId)) {
            deliveryRepository.saveAndFlush(WebhookDelivery.record(BtcPayGateway.PROVIDER_NAME, eventId,
                    event.deliveryId(), event.invoiceId(), event.type(), WebhookResult.UNKNOWN_INVOICE.name()));
        }
        return WebhookResult.UNKNOWN_INVOICE;
    }

    private BtcPayWebhookEvent parse(byte[] rawBody) {
        try {
            BtcPayWebhookEvent event = jsonMapper.readValue(rawBody, BtcPayWebhookEvent.class);
            if (event == null) {
                throw new MalformedWebhookException("Empty webhook body");
            }
            return event;
        } catch (JacksonException e) {
            throw new MalformedWebhookException("Webhook body is not valid JSON", e);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new MalformedWebhookException("Webhook is missing " + field);
        }
    }
}
