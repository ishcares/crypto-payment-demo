package com.ishita.payment.controller;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.entity.Refund;
import com.ishita.payment.enums.RefundReason;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.repository.RefundRepository;
import com.ishita.payment.repository.WebhookDeliveryRepository;

/**
 * The reconciliation report end to end: HTTP -> controller -> service -> real PostgreSQL,
 * with WireMock playing BTCPay.
 *
 * Each test answers "would the check catch this?" or "would it raise a false alarm here?".
 * A check that cries wolf is as useless as one that misses things, so both are tested.
 */
@AutoConfigureMockMvc
class ReconciliationApiIntegrationTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "STORE-REC";
    private static final String URL = "/api/reconciliation/report";
    private static final long EXPIRY = 1_765_000_000L;

    private static final WireMockServer BTCPAY = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        BTCPAY.start();
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("btcpay.base-url", BTCPAY::baseUrl);
        registry.add("btcpay.api-key", () -> "it-api-key");
        registry.add("btcpay.store-id", () -> STORE_ID);
        registry.add("btcpay.read-timeout", () -> "1s");
        registry.add("reconciliation.refund-reminder-after", () -> "3d");
    }

    @AfterAll
    static void stopFakeBtcPay() {
        BTCPAY.stop();
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private PaymentInvoiceRepository invoiceRepository;
    @Autowired
    private RefundRepository refundRepository;
    @Autowired
    private WebhookDeliveryRepository deliveryRepository;
    @Autowired
    private JdbcTemplate jdbc;

    // Before AND after: other test classes share this database.
    @BeforeEach
    @AfterEach
    void cleanUp() {
        BTCPAY.resetAll();
        deliveryRepository.deleteAll();
        refundRepository.deleteAll();
        invoiceRepository.deleteAll();
        orderRepository.deleteAll();
    }

    // ---- Helpers --------------------------------------------------------------------------------

    private Order pendingOrder() {
        return orderRepository.save(new Order("Pro plan", new BigDecimal("49.99"), "USD"));
    }

    private Order paidOrder() {
        Order order = new Order("Pro plan", new BigDecimal("49.99"), "USD");
        order.markPaid();
        return orderRepository.save(order);
    }

    private PaymentInvoice invoice(Order order, String invoiceId, boolean paymentHandled) {
        return invoice(order, invoiceId, paymentHandled, Instant.ofEpochSecond(EXPIRY));
    }

    private PaymentInvoice invoice(Order order, String invoiceId, boolean paymentHandled, Instant expiresAt) {
        PaymentInvoice invoice = PaymentInvoice.create(order, "BTCPAY", new GatewayInvoice(invoiceId,
                "https://btcpay.test/i/" + invoiceId, GatewayInvoiceStatus.NEW, expiresAt));
        if (paymentHandled) {
            invoice.markPaymentHandled();
        }
        return invoiceRepository.save(invoice);
    }

    /** What BTCPay answers when asked about an invoice. */
    private static void btcPaySays(String invoiceId, String status, String additionalStatus) {
        BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/" + invoiceId)).willReturn(okJson("""
                {"id": "%s", "storeId": "%s", "checkoutLink": "https://btcpay.test/i/%s",
                 "status": "%s", "additionalStatus": "%s", "expirationTime": %d}
                """.formatted(invoiceId, STORE_ID, invoiceId, status, additionalStatus, EXPIRY))));
    }

    private Refund openRefund(PaymentInvoice invoice, RefundReason reason, int daysOld) {
        Refund refund = refundRepository.save(Refund.open(invoice, reason));
        // The entity stamps "now" on save; move it back in time directly in the database.
        jdbc.update("update refunds set created_at = now() - make_interval(days => ?) where id = ?",
                daysOld, refund.getId());
        return refund;
    }

    private static Instant minutesAgo(long minutes) {
        return Instant.now().minus(Duration.ofMinutes(minutes));
    }

    private ResultActions report() throws Exception {
        return mockMvc.perform(get(URL)).andExpect(status().isOk());
    }

    // ---- Tests ----------------------------------------------------------------------------------

    @Test
    void healthyStoreIsAllClear() throws Exception {
        Order paid = paidOrder();
        invoice(paid, "INV-OK", true);
        btcPaySays("INV-OK", "Settled", "None");
        Order unpaid = pendingOrder();
        invoice(unpaid, "INV-UNPAID", false, minutesAgo(10)); // expired, but not long enough to be abandoned
        btcPaySays("INV-UNPAID", "Expired", "None");

        report()
                .andExpect(jsonPath("$.findings", hasSize(0)))
                .andExpect(jsonPath("$.notChecked", hasSize(0)))
                .andExpect(jsonPath("$.allClear").value(true))
                .andExpect(jsonPath("$.ordersChecked").value(2))
                .andExpect(jsonPath("$.invoicesChecked").value(2));
    }

    @Nested
    class MissedPayment {

        @Test
        void lostWebhookForASettledInvoiceIsFound() throws Exception {
            // The real case from the regtest run: BTCPay settled, but its webhook never arrived.
            Order order = pendingOrder();
            invoice(order, "INV-LOST", false);
            btcPaySays("INV-LOST", "Settled", "None");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"))
                    .andExpect(jsonPath("$.findings[0].severity").value("HIGH"))
                    .andExpect(jsonPath("$.findings[0].orderId").value(order.getId().toString()))
                    .andExpect(jsonPath("$.findings[0].invoiceId").value("INV-LOST"))
                    .andExpect(jsonPath("$.findings[0].facts.ourOrderStatus").value("PENDING"))
                    .andExpect(jsonPath("$.findings[0].facts.btcPayStatus").value("SETTLED"))
                    .andExpect(jsonPath("$.allClear").value(false))
                    // The local AI is off in tests, so the code-written explanation is used.
                    .andExpect(jsonPath("$.findings[0].explanation.writtenBy").value("template"))
                    .andExpect(jsonPath("$.findings[0].explanation.nextStep", containsString("Redeliver")));
        }

        @Test
        void reportWithoutExplanationsIsAvailableToo() throws Exception {
            invoice(pendingOrder(), "INV-LOST-NOEXPL", false);
            btcPaySays("INV-LOST-NOEXPL", "Settled", "None");

            mockMvc.perform(get(URL).param("explain", "false"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"))
                    .andExpect(jsonPath("$.findings[0].explanation").doesNotExist());
        }

        @Test
        void lostWebhookForALatePaymentIsFound() throws Exception {
            // BTCPay keeps late-paid invoices EXPIRED, so "only look at SETTLED" would miss this one.
            Order order = pendingOrder();
            invoice(order, "INV-LATE", false);
            btcPaySays("INV-LATE", "Expired", "PaidLate");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"))
                    .andExpect(jsonPath("$.findings[0].facts.btcPayAdditionalStatus").value("PAID_LATE"));
        }

        @Test
        void lostSecondPaymentOnAnAlreadyPaidOrderIsFound() throws Exception {
            // Customer paid twice; the second webhook was lost, so no refund was opened.
            Order order = paidOrder();
            invoice(order, "INV-FIRST", true);
            btcPaySays("INV-FIRST", "Settled", "None");
            invoice(order, "INV-SECOND", false);
            btcPaySays("INV-SECOND", "Settled", "None");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"))
                    .andExpect(jsonPath("$.findings[0].invoiceId").value("INV-SECOND"));
        }

        @Test
        void paymentStillConfirmingIsNotAnAlarm() throws Exception {
            // Seen but not confirmed yet: the webhook is probably still on its way.
            invoice(pendingOrder(), "INV-PROC", false);
            btcPaySays("INV-PROC", "Processing", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void latePaymentAlreadyRecordedForRefundIsNotAnAlarm() throws Exception {
            // Paid after the window: our app already opened a refund and marked the invoice handled.
            Order order = pendingOrder();
            PaymentInvoice inv = invoice(order, "INV-REFUNDED", true);
            btcPaySays("INV-REFUNDED", "Expired", "PaidLate");
            openRefund(inv, RefundReason.LATE_AFTER_WINDOW, 0);

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }
    }

    @Nested
    class PaidWithoutProof {

        @Test
        void paidOrderThatBtcPaySaysWasNeverPaidIsCritical() throws Exception {
            Order order = paidOrder();
            invoice(order, "INV-FAKE", true);
            btcPaySays("INV-FAKE", "Expired", "None");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("PAID_WITHOUT_PROOF"))
                    .andExpect(jsonPath("$.findings[0].severity").value("CRITICAL"))
                    .andExpect(jsonPath("$.findings[0].facts.btcPayStatuses", containsString("INV-FAKE=EXPIRED")));
        }

        @Test
        void paidOrderWithNoInvoiceAtAllIsCritical() throws Exception {
            Order order = paidOrder();

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("PAID_WITHOUT_PROOF"))
                    .andExpect(jsonPath("$.findings[0].orderId").value(order.getId().toString()))
                    .andExpect(jsonPath("$.findings[0].facts.invoiceCount").value("0"));
        }

        @Test
        void partPaymentIsNotProofOfAPaidOrder() throws Exception {
            Order order = paidOrder();
            invoice(order, "INV-PART", true);
            btcPaySays("INV-PART", "Expired", "PaidPartial");

            report().andExpect(jsonPath("$.findings[0].type").value("PAID_WITHOUT_PROOF"));
        }

        @Test
        void latePaymentInsideTheWindowIsValidProof() throws Exception {
            Order order = paidOrder();
            invoice(order, "INV-LATE-OK", true);
            btcPaySays("INV-LATE-OK", "Expired", "PaidLate");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void oneGoodInvoiceAmongSeveralIsEnoughProof() throws Exception {
            Order order = paidOrder();
            invoice(order, "INV-EXPIRED-FIRST", false);
            btcPaySays("INV-EXPIRED-FIRST", "Expired", "None");
            invoice(order, "INV-PAID-SECOND", true);
            btcPaySays("INV-PAID-SECOND", "Settled", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }
    }

    @Nested
    class OldOpenRefund {

        @Test
        void refundOpenLongerThanTheReminderTimeIsFound() throws Exception {
            Order order = pendingOrder();
            PaymentInvoice inv = invoice(order, "INV-OLD-REFUND", true);
            btcPaySays("INV-OLD-REFUND", "Expired", "PaidLate");
            Refund refund = openRefund(inv, RefundReason.LATE_AFTER_WINDOW, 4);

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("OLD_OPEN_REFUND"))
                    .andExpect(jsonPath("$.findings[0].severity").value("MEDIUM"))
                    .andExpect(jsonPath("$.findings[0].facts.refundId").value(refund.getId().toString()))
                    .andExpect(jsonPath("$.findings[0].facts.reason").value("LATE_AFTER_WINDOW"))
                    .andExpect(jsonPath("$.findings[0].summary", containsString("open for about 4 day(s)")));
        }

        @Test
        void recentRefundIsNotFlaggedYet() throws Exception {
            PaymentInvoice inv = invoice(pendingOrder(), "INV-NEW-REFUND", true);
            btcPaySays("INV-NEW-REFUND", "Expired", "PaidLate");
            openRefund(inv, RefundReason.LATE_AFTER_WINDOW, 2);

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void finishedRefundIsNotFlagged() throws Exception {
            PaymentInvoice inv = invoice(pendingOrder(), "INV-DONE-REFUND", true);
            btcPaySays("INV-DONE-REFUND", "Expired", "PaidLate");
            Refund refund = openRefund(inv, RefundReason.LATE_AFTER_WINDOW, 10);
            Refund loaded = refundRepository.findById(refund.getId()).orElseThrow();
            loaded.markDone();
            refundRepository.save(loaded);

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }
    }

    @Nested
    class AbandonedOrder {

        @Test
        void orderWhoseLastInvoiceExpiredTwoHoursAgoWithNoMoneyIsFlagged() throws Exception {
            Order order = pendingOrder();
            invoice(order, "INV-GONE", false, minutesAgo(120));
            btcPaySays("INV-GONE", "Expired", "None");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("ABANDONED_ORDER"))
                    .andExpect(jsonPath("$.findings[0].severity").value("LOW"))
                    .andExpect(jsonPath("$.findings[0].orderId").value(order.getId().toString()))
                    .andExpect(jsonPath("$.findings[0].invoiceId").value("INV-GONE"))
                    .andExpect(jsonPath("$.findings[0].facts.minutesSinceLastExpiry").value("120"));
        }

        @Test
        void orderWhoseInvoiceExpired30MinutesAgoIsNotFlaggedYet() throws Exception {
            // Still inside the 60-min late-payment window: money could still arrive.
            invoice(pendingOrder(), "INV-RECENT", false, minutesAgo(30));
            btcPaySays("INV-RECENT", "Expired", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void orderWithAPaymentStillConfirmingIsNotFlagged() throws Exception {
            invoice(pendingOrder(), "INV-CONFIRMING", false, minutesAgo(120));
            btcPaySays("INV-CONFIRMING", "Processing", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void paidOrderIsNeverFlagged() throws Exception {
            invoice(paidOrder(), "INV-PAID", true, minutesAgo(120));
            btcPaySays("INV-PAID", "Settled", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void orderWithNoInvoiceIsNotChecked() throws Exception {
            // The customer never clicked Pay: no money moved, nothing to reconcile.
            pendingOrder();

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void customerWhoTriedAgainRecentlyIsNotFlaggedEvenIfAnOlderInvoiceExpiredLongAgo() throws Exception {
            // The clock starts at the LAST invoice's expiry: each new invoice is a new chance to pay.
            Order order = pendingOrder();
            invoice(order, "INV-FIRST-TRY", false, minutesAgo(180));
            btcPaySays("INV-FIRST-TRY", "Expired", "None");
            invoice(order, "INV-SECOND-TRY", false, minutesAgo(20));
            btcPaySays("INV-SECOND-TRY", "Expired", "None");

            report().andExpect(jsonPath("$.findings", hasSize(0)));
        }

        @Test
        void partPaymentIsAMissedPaymentNotAnAbandonedOrder() throws Exception {
            // Any money at all means the customer did not give up.
            invoice(pendingOrder(), "INV-PART-PAID", false, minutesAgo(120));
            btcPaySays("INV-PART-PAID", "Expired", "PaidPartial");

            report()
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"));
        }
    }

    @Nested
    class Safety {

        @Test
        void mostSeriousFindingsComeFirst() throws Exception {
            PaymentInvoice refunded = invoice(pendingOrder(), "INV-R", true);
            btcPaySays("INV-R", "Expired", "PaidLate");
            openRefund(refunded, RefundReason.LATE_AFTER_WINDOW, 5);
            invoice(pendingOrder(), "INV-M", false);
            btcPaySays("INV-M", "Settled", "None");
            paidOrder();

            report()
                    .andExpect(jsonPath("$.findings", hasSize(3)))
                    .andExpect(jsonPath("$.findings[0].severity").value("CRITICAL"))
                    .andExpect(jsonPath("$.findings[1].severity").value("HIGH"))
                    .andExpect(jsonPath("$.findings[2].severity").value("MEDIUM"));
        }

        @Test
        void btcPayNotAnsweringIsReportedNeverHidden() throws Exception {
            // One invoice can't be checked; the other still is.
            Order down = paidOrder();
            invoice(down, "INV-DOWN", true);
            BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/INV-DOWN"))
                    .willReturn(aResponse().withStatus(500)));
            invoice(pendingOrder(), "INV-LOST2", false);
            btcPaySays("INV-LOST2", "Settled", "None");

            report()
                    .andExpect(jsonPath("$.notChecked", hasSize(1)))
                    .andExpect(jsonPath("$.notChecked[0]", containsString("INV-DOWN")))
                    .andExpect(jsonPath("$.allClear").value(false))
                    // No guessing: the unchecked PAID order is NOT reported as "paid without proof".
                    .andExpect(jsonPath("$.findings", hasSize(1)))
                    .andExpect(jsonPath("$.findings[0].invoiceId").value("INV-LOST2"));
        }

        @Test
        void runningTheReportChangesNothing() throws Exception {
            Order order = pendingOrder();
            PaymentInvoice inv = invoice(order, "INV-RO", false);
            btcPaySays("INV-RO", "Settled", "None");
            long orderVersion = orderRepository.findById(order.getId()).orElseThrow().getVersion();
            long invoiceVersion = invoiceRepository.findById(inv.getId()).orElseThrow().getVersion();

            report().andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"));
            report().andExpect(jsonPath("$.findings[0].type").value("MISSED_PAYMENT"));

            Order after = orderRepository.findById(order.getId()).orElseThrow();
            PaymentInvoice invAfter = invoiceRepository.findById(inv.getId()).orElseThrow();
            assertThat(after.getStatus().name()).isEqualTo("PENDING");   // NOT fixed automatically
            assertThat(after.getVersion()).isEqualTo(orderVersion);
            assertThat(invAfter.getVersion()).isEqualTo(invoiceVersion);
            assertThat(invAfter.isPaymentHandled()).isFalse();
            assertThat(refundRepository.count()).isZero();
        }

        @Test
        void eachInvoiceIsAskedAboutOnlyOncePerRun() throws Exception {
            // A PAID order's invoice is needed by two checks; BTCPay should still be asked once.
            Order order = paidOrder();
            invoice(order, "INV-ONCE", true);
            btcPaySays("INV-ONCE", "Settled", "None");

            report();

            BTCPAY.verify(1, getRequestedFor(urlEqualTo("/api/v1/invoices/INV-ONCE")));
        }

        @Test
        void ordersOlderThanTheLookbackAreNotChecked() throws Exception {
            Order old = paidOrder();
            jdbc.update("update orders set created_at = now() - interval '40 days' where id = ?", old.getId());

            report()
                    .andExpect(jsonPath("$.findings", hasSize(0)))
                    .andExpect(jsonPath("$.ordersChecked").value(0));
        }
    }
}
