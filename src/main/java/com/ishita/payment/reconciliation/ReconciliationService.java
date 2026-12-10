package com.ishita.payment.reconciliation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.entity.Refund;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.enums.RefundStatus;
import com.ishita.payment.gateway.GatewayAdditionalStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.gateway.PaymentGateway;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.repository.RefundRepository;

/**
 * Compares our records with BTCPay's and lists every mismatch, for a person to look at.
 *
 * READ-ONLY by design: it never changes an order, an invoice or a refund, and never moves money.
 * A finding is a question for a person ("why is this different?"), not an instruction.
 *
 * How a run works:
 *  1. Read a snapshot of our records in one short read-only transaction.
 *  2. Ask BTCPay about each invoice, OUTSIDE any transaction (a slow BTCPay must not hold a
 *     database connection open).
 *  3. Compare, and list the findings, most serious first.
 *
 * If BTCPay can't answer for an invoice, that invoice goes in "notChecked". It is never
 * silently skipped, so an empty findings list can't hide an outage.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final OrderRepository orderRepository;
    private final PaymentInvoiceRepository invoiceRepository;
    private final RefundRepository refundRepository;
    private final PaymentGateway paymentGateway;
    private final ReconciliationProperties properties;
    private final Clock clock;
    private final TransactionTemplate readOnlyTransaction;

    public ReconciliationService(OrderRepository orderRepository,
                                 PaymentInvoiceRepository invoiceRepository,
                                 RefundRepository refundRepository,
                                 PaymentGateway paymentGateway,
                                 ReconciliationProperties properties,
                                 Clock clock,
                                 PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.invoiceRepository = invoiceRepository;
        this.refundRepository = refundRepository;
        this.paymentGateway = paymentGateway;
        this.properties = properties;
        this.clock = clock;
        this.readOnlyTransaction = new TransactionTemplate(transactionManager);
        this.readOnlyTransaction.setReadOnly(true);
    }

    // ---- Snapshot of our records (plain values, no database objects leave the transaction) ----

    private record InvoiceRow(UUID orderId, OrderStatus orderStatus, String invoiceId, boolean paymentHandled,
                              Instant expiresAt) {
    }

    private record RefundRow(UUID refundId, UUID orderId, String invoiceId, String reason, Instant openedAt) {
    }

    private record Snapshot(List<UUID> paidOrderIds, List<InvoiceRow> invoices, List<RefundRow> openRefunds) {
    }

    public ReconciliationReport run() {
        Instant now = clock.instant();
        Instant since = now.minus(properties.lookback());

        // 1. Our side.
        Snapshot snapshot = readOnlyTransaction.execute(status -> readSnapshot(since));

        // 2. BTCPay's side: one question per invoice, asked once even if two checks need it.
        Map<String, GatewayInvoice> btcPay = new LinkedHashMap<>();
        List<String> notChecked = new ArrayList<>();
        for (InvoiceRow row : snapshot.invoices()) {
            askBtcPay(row.invoiceId()).ifPresentOrElse(
                    answer -> btcPay.put(row.invoiceId(), answer),
                    () -> notChecked.add("Invoice " + row.invoiceId() + " of order " + row.orderId()
                            + ": BTCPay did not answer, so it was not checked"));
        }

        // 3. Compare.
        List<Finding> findings = new ArrayList<>();
        findings.addAll(missedPayments(snapshot.invoices(), btcPay));
        findings.addAll(paidWithoutProof(snapshot, btcPay));
        findings.addAll(oldOpenRefunds(snapshot.openRefunds(), now));
        findings.addAll(abandonedOrders(snapshot.invoices(), btcPay, now));
        findings.sort(Comparator.comparing(Finding::severity));

        long orders = Stream.concat(
                snapshot.invoices().stream().map(InvoiceRow::orderId),
                snapshot.paidOrderIds().stream()).distinct().count();
        log.info("Reconciliation: {} findings, {} invoices not checked", findings.size(), notChecked.size());
        return new ReconciliationReport(now, since, (int) orders, btcPay.size(), findings, notChecked);
    }

    private Snapshot readSnapshot(Instant since) {
        List<InvoiceRow> invoices = invoiceRepository.findByCreatedAtAfter(since).stream()
                .map(i -> new InvoiceRow(i.getOrder().getId(), i.getOrder().getStatus(),
                        i.getProviderInvoiceId(), i.isPaymentHandled(), i.getExpiresAt()))
                .toList();
        List<UUID> paidOrders = orderRepository.findByStatusAndCreatedAtAfter(OrderStatus.PAID, since).stream()
                .map(Order::getId)
                .toList();
        // Open refunds are checked whatever their age: an old forgotten one is exactly the point.
        List<RefundRow> openRefunds = refundRepository.findByStatusOrderByCreatedAtAsc(RefundStatus.OPEN).stream()
                .map(ReconciliationService::toRow)
                .toList();
        return new Snapshot(paidOrders, invoices, openRefunds);
    }

    private static RefundRow toRow(Refund refund) {
        PaymentInvoice invoice = refund.getInvoice();
        return new RefundRow(refund.getId(), refund.getOrder().getId(),
                invoice == null ? null : invoice.getProviderInvoiceId(),
                refund.getReason().name(), refund.getCreatedAt());
    }

    private Optional<GatewayInvoice> askBtcPay(String invoiceId) {
        try {
            return Optional.of(paymentGateway.getInvoice(invoiceId));
        } catch (PaymentGatewayNotConfiguredException e) {
            throw e; // nothing can be checked at all: the whole run fails (503), loudly
        } catch (PaymentGatewayException e) {
            log.warn("Reconciliation could not ask BTCPay about invoice {}: {}", invoiceId, e.getMessage());
            return Optional.empty();
        }
    }

    // ---- Check 1: money BTCPay has, that we never recorded ------------------------------------

    private List<Finding> missedPayments(List<InvoiceRow> invoices, Map<String, GatewayInvoice> btcPay) {
        List<Finding> findings = new ArrayList<>();
        for (InvoiceRow row : invoices) {
            GatewayInvoice truth = btcPay.get(row.invoiceId());
            if (truth == null || row.paymentHandled() || !hasConfirmedMoney(truth)) {
                continue;
            }
            findings.add(Finding.of(FindingType.MISSED_PAYMENT, row.orderId(), row.invoiceId(),
                    "BTCPay shows money received for invoice " + row.invoiceId()
                            + ", but our app never recorded it: order is " + row.orderStatus()
                            + " and no refund was opened.",
                    facts("ourOrderStatus", row.orderStatus().name(),
                            "btcPayStatus", truth.status().name(),
                            "btcPayAdditionalStatus", truth.additionalStatus().name(),
                            "ourPaymentHandled", "false")));
        }
        return findings;
    }

    /**
     * Money that BTCPay counts as received and final:
     *  - SETTLED (paid in full and confirmed), or
     *  - EXPIRED but paid late or paid in part (BTCPay keeps such invoices EXPIRED).
     * PROCESSING (seen but not confirmed) is NOT counted: the webhook may still be on its way.
     */
    static boolean hasConfirmedMoney(GatewayInvoice truth) {
        return truth.status() == GatewayInvoiceStatus.SETTLED
                || (truth.status() == GatewayInvoiceStatus.EXPIRED
                    && (truth.additionalStatus() == GatewayAdditionalStatus.PAID_LATE
                        || truth.additionalStatus() == GatewayAdditionalStatus.PAID_PARTIAL));
    }

    // ---- Check 2: PAID orders that BTCPay can't back up ---------------------------------------

    private List<Finding> paidWithoutProof(Snapshot snapshot, Map<String, GatewayInvoice> btcPay) {
        Map<UUID, List<InvoiceRow>> invoicesByOrder = snapshot.invoices().stream()
                .collect(Collectors.groupingBy(InvoiceRow::orderId));

        List<Finding> findings = new ArrayList<>();
        for (UUID orderId : snapshot.paidOrderIds()) {
            List<InvoiceRow> invoices = invoicesByOrder.getOrDefault(orderId, List.of());
            if (invoices.isEmpty()) {
                findings.add(Finding.of(FindingType.PAID_WITHOUT_PROOF, orderId, null,
                        "Order is PAID but has no BTCPay invoice at all.",
                        facts("ourOrderStatus", "PAID", "invoiceCount", "0")));
                continue;
            }
            boolean anyUnchecked = invoices.stream().anyMatch(i -> !btcPay.containsKey(i.invoiceId()));
            boolean proven = invoices.stream()
                    .map(i -> btcPay.get(i.invoiceId()))
                    .anyMatch(truth -> truth != null && provesPayment(truth));
            if (proven || anyUnchecked) {
                continue; // unchecked invoices are already listed in notChecked: don't guess
            }
            String statuses = invoices.stream()
                    .map(i -> i.invoiceId() + "=" + btcPay.get(i.invoiceId()).status()
                            + "/" + btcPay.get(i.invoiceId()).additionalStatus())
                    .collect(Collectors.joining(", "));
            findings.add(Finding.of(FindingType.PAID_WITHOUT_PROOF, orderId, invoices.getFirst().invoiceId(),
                    "Order is PAID, but BTCPay shows no confirmed full payment for any of its "
                            + invoices.size() + " invoice(s).",
                    facts("ourOrderStatus", "PAID",
                            "invoiceCount", String.valueOf(invoices.size()),
                            "btcPayStatuses", statuses)));
        }
        return findings;
    }

    /** A full, confirmed payment: what has to exist behind every PAID order. Part payments don't count. */
    static boolean provesPayment(GatewayInvoice truth) {
        return truth.status() == GatewayInvoiceStatus.SETTLED
                || (truth.status() == GatewayInvoiceStatus.EXPIRED
                    && truth.additionalStatus() == GatewayAdditionalStatus.PAID_LATE);
    }

    // ---- Check 3: refunds a customer has been waiting on too long ------------------------------

    private List<Finding> oldOpenRefunds(List<RefundRow> openRefunds, Instant now) {
        Instant tooOld = now.minus(properties.refundReminderAfter());
        return openRefunds.stream()
                .filter(r -> r.openedAt().isBefore(tooOld))
                .map(r -> {
                    Duration age = Duration.between(r.openedAt(), now);
                    return Finding.of(FindingType.OLD_OPEN_REFUND, r.orderId(), r.invoiceId(),
                            "Refund (" + r.reason() + ") has been open for about " + roundedDays(age)
                                    + " day(s); the reminder time is " + properties.refundReminderAfter().toDays()
                                    + " day(s).",
                            facts("refundId", r.refundId().toString(),
                                    "reason", r.reason(),
                                    "openedAt", r.openedAt().toString(),
                                    "openForHours", String.valueOf(age.toHours())));
                })
                .toList();
    }

    // ---- Check 5: orders the customer gave up on ----------------------------------------------

    /**
     * A PENDING order is "abandoned" when the customer clicked Pay at least once, no money at all
     * arrived for any of its invoices, and its LAST invoice expired longer ago than the setting
     * (default 75 min = the 60-min late-payment window + a 15-min buffer).
     *
     * Why the LAST invoice: each new invoice is a new chance to pay. A customer who comes back and
     * clicks Pay again must not be flagged because of an old invoice.
     * Orders with no invoice are not checked: no money moved, so there is nothing to reconcile.
     */
    private List<Finding> abandonedOrders(List<InvoiceRow> invoices, Map<String, GatewayInvoice> btcPay,
                                          Instant now) {
        Map<UUID, List<InvoiceRow>> pendingByOrder = invoices.stream()
                .filter(i -> i.orderStatus() == OrderStatus.PENDING)
                .collect(Collectors.groupingBy(InvoiceRow::orderId, LinkedHashMap::new, Collectors.toList()));

        List<Finding> findings = new ArrayList<>();
        pendingByOrder.forEach((orderId, orderInvoices) -> {
            if (orderInvoices.stream().anyMatch(i -> !btcPay.containsKey(i.invoiceId()))) {
                return; // an invoice couldn't be checked (listed in notChecked): don't guess
            }
            if (orderInvoices.stream().anyMatch(i -> anyMoneySeen(btcPay.get(i.invoiceId())))) {
                return; // the customer paid something: that's check 1's job, or still confirming
            }
            InvoiceRow lastInvoice = orderInvoices.stream()
                    .max(Comparator.comparing(InvoiceRow::expiresAt))
                    .orElseThrow();
            Instant lastExpiry = lastInvoice.expiresAt();
            if (now.isBefore(lastExpiry.plus(properties.abandonedAfterExpiry()))) {
                return; // still inside the late-payment window (+ buffer): money could still come
            }
            long minutes = Duration.between(lastExpiry, now).toMinutes();
            findings.add(Finding.of(FindingType.ABANDONED_ORDER, orderId, lastInvoice.invoiceId(),
                    "Order is PENDING with no payment; its last invoice expired " + minutes
                            + " minute(s) ago. The customer probably gave up.",
                    facts("ourOrderStatus", "PENDING",
                            "invoiceCount", String.valueOf(orderInvoices.size()),
                            "lastInvoiceExpiredAt", lastExpiry.toString(),
                            "minutesSinceLastExpiry", String.valueOf(minutes))));
        });
        return findings;
    }

    /**
     * Any sign of money at all, confirmed or not, full or partial. Stricter than hasConfirmedMoney
     * on purpose: an order with ANY payment on its way is not abandoned.
     */
    static boolean anyMoneySeen(GatewayInvoice truth) {
        return truth.status() == GatewayInvoiceStatus.PROCESSING
                || truth.status() == GatewayInvoiceStatus.SETTLED
                || truth.status() == GatewayInvoiceStatus.INVALID // paid, but failed to confirm
                || truth.additionalStatus() == GatewayAdditionalStatus.PAID_LATE
                || truth.additionalStatus() == GatewayAdditionalStatus.PAID_PARTIAL
                || truth.additionalStatus() == GatewayAdditionalStatus.PAID_OVER;
    }

    /**
     * Whole days, rounded to the nearest day (not cut off): if the database's clock is a few
     * seconds ahead of the app's, "4 days minus 2 seconds" should still read as 4 days.
     */
    static long roundedDays(Duration age) {
        return Math.round(age.toMinutes() / (24.0 * 60));
    }

    private static Map<String, String> facts(String... keyValues) {
        Map<String, String> facts = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            facts.put(keyValues[i], keyValues[i + 1]);
        }
        return facts;
    }
}
