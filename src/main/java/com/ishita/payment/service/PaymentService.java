package com.ishita.payment.service;

import com.ishita.payment.config.PaymentProperties;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.exception.OrderNotFoundException;
import com.ishita.payment.exception.OrderNotPayableException;
import com.ishita.payment.gateway.CreateInvoiceCommand;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.PaymentGateway;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * "The customer wants to pay this order": returns a payment link, creating an invoice only when needed.
 *
 * Rules:
 *  - Only PENDING orders can be paid. An expired invoice does NOT expire the order.
 *  - Reuse the newest invoice if it is still usable; otherwise create a new one.
 *         The order row is LOCKED while we decide, so two simultaneous clicks can't both create one.
 *  - If BTCPay fails, its exception passes through untouched (-> 502 / 504) and the
 *         transaction rolls back, so nothing half-done is saved.
 *
 * Trade-off: the lock (and a database connection) is held while we wait for BTCPay. That is why
 * the BTCPay timeouts are short: the lock is held for at most about connect + read timeout.
 * Only requests for the SAME order wait; other orders are not affected.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final OrderRepository orderRepository;
    private final PaymentInvoiceRepository invoiceRepository;
    private final PaymentGateway paymentGateway;
    private final PaymentProperties paymentProperties;
    private final Clock clock;

    public PaymentService(OrderRepository orderRepository,
                          PaymentInvoiceRepository invoiceRepository,
                          PaymentGateway paymentGateway,
                          PaymentProperties paymentProperties,
                          Clock clock) {
        this.orderRepository = orderRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentGateway = paymentGateway;
        this.paymentProperties = paymentProperties;
        this.clock = clock;
    }

    /** The invoice the customer should pay, and whether it was just created (true) or reused (false). */
    public record PaymentRequestResult(PaymentInvoice invoice, boolean created) {
    }

    @Transactional
    public PaymentRequestResult requestPayment(UUID orderId) {
        // 1. Lock the order. A second request for the same order waits here.
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        // 2. Only PENDING orders can be paid.
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new OrderNotPayableException(orderId, order.getStatus());
        }

        // 3. Reuse the newest invoice if it is still usable.
        Instant now = clock.instant();
        Optional<PaymentInvoice> newest = invoiceRepository.findFirstByOrder_IdOrderByCreatedAtDesc(orderId);
        if (newest.isPresent() && isReusable(newest.get(), now)) {
            log.info("Reusing invoice {} ({}) for order {}",
                    newest.get().getProviderInvoiceId(), newest.get().getStatus(), orderId);
            return new PaymentRequestResult(newest.get(), false);
        }

        // 4. Otherwise ask the gateway for a new invoice. If it fails, the exception rolls back
        //    the transaction: nothing is saved and the lock is released.
        GatewayInvoice gatewayInvoice = paymentGateway.createInvoice(new CreateInvoiceCommand(
                order.getId(), order.getAmount(), order.getCurrency(), order.getProductName()));

        PaymentInvoice saved = invoiceRepository.save(
                PaymentInvoice.create(order, paymentGateway.name(), gatewayInvoice));
        log.info("Created invoice {} for order {} (expires {})",
                saved.getProviderInvoiceId(), orderId, saved.getExpiresAt());
        return new PaymentRequestResult(saved, true);
    }

    /**
     * May the customer be given this invoice again instead of a new one?
     *
     *  NEW         reuse only if it has more than the margin (2 min) left; otherwise there's no
     *              time to pay it, so a fresh one is better
     *  PROCESSING  reuse: the customer already paid and it's waiting for confirmations;
     *              a new invoice would invite a second payment
     *  SETTLED     reuse: money already received (the webhook may just not have updated the order
     *              yet); a new invoice would invite a second payment
     *  EXPIRED,
     *  INVALID     never: create a new one (the customer retries on the same, still PENDING order)
     */
    boolean isReusable(PaymentInvoice invoice, Instant now) {
        return switch (invoice.getStatus()) {
            case NEW -> invoice.getExpiresAt().isAfter(now.plus(paymentProperties.invoiceReuseMargin()));
            case PROCESSING, SETTLED -> true;
            case EXPIRED, INVALID -> false;
        };
    }
}
