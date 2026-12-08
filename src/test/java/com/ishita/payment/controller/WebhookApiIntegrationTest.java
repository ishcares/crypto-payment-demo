package com.ishita.payment.controller;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.entity.Refund;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.enums.RefundReason;
import com.ishita.payment.enums.RefundStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.repository.RefundRepository;
import com.ishita.payment.repository.WebhookDeliveryRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The webhook end to end: HTTP -> controller -> service -> real PostgreSQL, with WireMock playing
 * BTCPay. Only BTCPay is fake; the signature check, the database rules and the transaction are real.
 *
 * Each test answers one question a client or reviewer would ask: "what happens if ...?"
 */
@AutoConfigureMockMvc
class WebhookApiIntegrationTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "STORE-WH";
    private static final String SECRET = "it-webhook-secret";
    private static final String URL = "/api/webhooks/payments";
    /** When BTCPay says the invoices in these tests expired (Unix seconds). */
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
        registry.add("btcpay.webhook.secret", () -> SECRET);
        registry.add("btcpay.webhook.max-body-size", () -> "2KB");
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

    private Order newOrder() {
        return orderRepository.save(new Order("Pro plan", new BigDecimal("49.99"), "USD"));
    }

    private PaymentInvoice newInvoice(Order order, String invoiceId) {
        return invoiceRepository.save(PaymentInvoice.create(order, "BTCPAY", new GatewayInvoice(invoiceId,
                "https://btcpay.test/i/" + invoiceId, GatewayInvoiceStatus.NEW, Instant.ofEpochSecond(EXPIRY))));
    }

    /** What BTCPay answers when we ask about an invoice. */
    private static void btcPaySays(String invoiceId, String status, String additionalStatus) {
        BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/" + invoiceId)).willReturn(okJson("""
                {"id": "%s", "storeId": "%s", "checkoutLink": "https://btcpay.test/i/%s",
                 "status": "%s", "additionalStatus": "%s", "expirationTime": %d}
                """.formatted(invoiceId, STORE_ID, invoiceId, status, additionalStatus, EXPIRY))));
    }

    /** BTCPay's list of payments for an invoice: one payment, received `secondsAfterExpiry` late. */
    private static void btcPayPayment(String invoiceId, long secondsAfterExpiry, String paymentStatus) {
        BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/" + invoiceId + "/payment-methods"))
                .willReturn(okJson("""
                        [{"paymentMethodId": "BTC-CHAIN",
                          "payments": [{"id": "tx-1", "receivedDate": %d, "value": "0.0005", "status": "%s"}]}]
                        """.formatted(EXPIRY + secondsAfterExpiry, paymentStatus))));
    }

    private static String event(String deliveryId, String type, String invoiceId) {
        return eventJson(deliveryId, null, false, type, STORE_ID, invoiceId);
    }

    private static String eventJson(String deliveryId, String originalDeliveryId, boolean redelivery,
                                    String type, String storeId, String invoiceId) {
        return """
                {"deliveryId": "%s", "webhookId": "WH-1", "originalDeliveryId": %s, "isRedelivery": %s,
                 "type": "%s", "timestamp": %d, "storeId": "%s", "invoiceId": "%s"}
                """.formatted(deliveryId, originalDeliveryId == null ? "null" : "\"" + originalDeliveryId + "\"",
                redelivery, type, EXPIRY, storeId, invoiceId);
    }

    /** Sign exactly like BTCPay: "sha256=" + hex(HMAC-SHA256(secret, body bytes)). */
    private static String sign(String body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ResultActions send(String body) throws Exception {
        return send(body, sign(body, SECRET));
    }

    private ResultActions send(String body, String signature) throws Exception {
        var request = post(URL).contentType(MediaType.APPLICATION_JSON).content(body);
        if (signature != null) {
            request.header("BTCPay-Sig", signature);
        }
        return mockMvc.perform(request);
    }

    private OrderStatus statusOf(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    private List<Refund> refundsOf(Order order) {
        return refundRepository.findByOrder_IdOrderByCreatedAtAsc(order.getId());
    }

    // ---- Paid on time ----------------------------------------------------------------------------

    @Nested
    class PaidOnTime {

        @Test
        void settledInvoiceMakesTheOrderPaid() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Settled", "None");

            send(event("D-1", "InvoiceSettled", "INV-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("ORDER_PAID"));

            assertEquals(OrderStatus.PAID, statusOf(order));
            PaymentInvoice invoice = invoiceRepository.findByProviderAndProviderInvoiceId("BTCPAY", "INV-1").orElseThrow();
            assertEquals(GatewayInvoiceStatus.SETTLED, invoice.getStatus(), "status copied from BTCPay");
            assertTrue(invoice.isPaymentHandled());
            assertTrue(deliveryRepository.existsByProviderAndEventId("BTCPAY", "D-1"), "receipt kept");
        }

        @Test
        void theMessageIsNeverTrustedOnlyBtcPaysAnswer() throws Exception {
            // A correctly signed message says "settled", but BTCPay says the invoice is still New
            // (e.g. a replayed or confused message). We believe BTCPay: nothing is delivered.
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "New", "None");

            send(event("D-1", "InvoiceSettled", "INV-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("NO_CHANGE"));

            assertEquals(OrderStatus.PENDING, statusOf(order));
        }

        @Test
        void overpaidOrderIsDeliveredAndTheExtraRecordedForRefund() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Settled", "PaidOver");

            send(event("D-1", "InvoiceSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("ORDER_PAID_OVERPAID"));

            assertEquals(OrderStatus.PAID, statusOf(order));
            assertEquals(RefundReason.OVERPAID, refundsOf(order).get(0).getReason());
        }
    }

    // ---- The same news arriving more than once -----------------------------------------------------

    @Nested
    class Repeats {

        @Test
        void aResendOfTheSameEventChangesNothing() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Settled", "None");
            send(event("D-1", "InvoiceSettled", "INV-1")).andExpect(jsonPath("$.result").value("ORDER_PAID"));

            // BTCPay resends: new delivery id, pointing back to the first one.
            send(eventJson("D-2", "D-1", true, "InvoiceSettled", STORE_ID, "INV-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("DUPLICATE"));

            assertEquals(1, deliveryRepository.count());
            BTCPAY.verify(1, getRequestedFor(urlEqualTo("/api/v1/invoices/INV-1")));
        }

        @Test
        void aDifferentEventAboutAnAlreadyPaidInvoiceCountsTheMoneyOnce() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Settled", "None");
            send(event("D-1", "InvoiceSettled", "INV-1")).andExpect(jsonPath("$.result").value("ORDER_PAID"));

            send(event("D-2", "InvoicePaymentSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("ALREADY_HANDLED"));

            assertTrue(refundsOf(order).isEmpty(), "not mistaken for a second payment");
        }

        @Test
        void twoCopiesArrivingAtTheSameMomentAreHandledOnce() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Settled", "None");
            String body = event("D-1", "InvoiceSettled", "INV-1");

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    String json = send(body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                    return JsonPath.read(json, "$.result");
                }));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get());
            }
            pool.shutdown();

            assertTrue(outcomes.contains("ORDER_PAID"), "one copy did the work: " + outcomes);
            assertTrue(outcomes.contains("DUPLICATE"), "the other saw it was done: " + outcomes);
            assertEquals(1, deliveryRepository.count());
        }

        @Test
        void customerWhoPaidTwoInvoicesGetsTheSecondRefunded() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            newInvoice(order, "INV-2");
            btcPaySays("INV-1", "Settled", "None");
            btcPaySays("INV-2", "Settled", "None");

            send(event("D-1", "InvoiceSettled", "INV-1")).andExpect(jsonPath("$.result").value("ORDER_PAID"));
            send(event("D-2", "InvoiceSettled", "INV-2")).andExpect(jsonPath("$.result").value("REFUND_PAID_TWICE"));

            assertEquals(OrderStatus.PAID, statusOf(order));
            List<Refund> refunds = refundsOf(order);
            assertEquals(1, refunds.size());
            assertEquals(RefundReason.PAID_TWICE, refunds.get(0).getReason());
            assertEquals(RefundStatus.OPEN, refunds.get(0).getStatus());
        }
    }

    // ---- Late, partial and expired ---------------------------------------------------------------

    @Nested
    class LateAndExpired {

        @Test
        void latePaymentWithinTheWindowIsDelivered() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "PaidLate");   // BTCPay never says "Settled" for late money
            btcPayPayment("INV-1", 30 * 60, "Settled");   // received 30 minutes after expiry

            send(event("D-1", "InvoicePaymentSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("ORDER_PAID_LATE"));

            assertEquals(OrderStatus.PAID, statusOf(order));
            assertTrue(refundsOf(order).isEmpty());
        }

        @Test
        void latePaymentAfterTheWindowIsRecordedForRefund() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "PaidLate");
            btcPayPayment("INV-1", 2 * 60 * 60, "Settled"); // received 2 hours after expiry

            send(event("D-1", "InvoicePaymentSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("REFUND_LATE_AFTER_WINDOW"));

            assertEquals(OrderStatus.PENDING, statusOf(order), "not delivered");
            assertEquals(RefundReason.LATE_AFTER_WINDOW, refundsOf(order).get(0).getReason());
        }

        @Test
        void latePaymentIsNotDeliveredUntilConfirmed() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "PaidLate");
            btcPayPayment("INV-1", 10 * 60, "Processing"); // seen, not confirmed

            send(event("D-1", "InvoiceExpired", "INV-1"))
                    .andExpect(jsonPath("$.result").value("WAITING_FOR_CONFIRMATION"));
            assertEquals(OrderStatus.PENDING, statusOf(order));

            // Later the payment confirms and BTCPay tells us again.
            btcPayPayment("INV-1", 10 * 60, "Settled");
            send(event("D-2", "InvoicePaymentSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("ORDER_PAID_LATE"));
            assertEquals(OrderStatus.PAID, statusOf(order));
        }

        @Test
        void latePaymentInTwoPartsWaitsUntilBothAreConfirmed() throws Exception {
            // The customer paid in two transactions: one confirmed, one still unconfirmed.
            // Delivering now would mean delivering on money that might never arrive.
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "PaidLate");
            BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/INV-1/payment-methods")).willReturn(okJson("""
                    [{"paymentMethodId": "BTC-CHAIN", "payments": [
                       {"id": "tx-1", "receivedDate": %d, "value": "0.0003", "status": "Settled"},
                       {"id": "tx-2", "receivedDate": %d, "value": "0.0002", "status": "Processing"}]}]
                    """.formatted(EXPIRY + 5 * 60, EXPIRY + 10 * 60))));

            send(event("D-1", "InvoicePaymentSettled", "INV-1"))
                    .andExpect(jsonPath("$.result").value("WAITING_FOR_CONFIRMATION"));

            assertEquals(OrderStatus.PENDING, statusOf(order));
        }

        @Test
        void unpaidExpiryKeepsTheOrderOpenForAnotherTry() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "None");

            send(event("D-1", "InvoiceExpired", "INV-1"))
                    .andExpect(jsonPath("$.result").value("INVOICE_EXPIRED"));

            assertEquals(OrderStatus.PENDING, statusOf(order));
            assertEquals(GatewayInvoiceStatus.EXPIRED,
                    invoiceRepository.findByProviderAndProviderInvoiceId("BTCPAY", "INV-1").orElseThrow().getStatus());
        }

        @Test
        void partPaymentOnAnExpiredInvoiceIsRecordedForRefund() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            btcPaySays("INV-1", "Expired", "PaidPartial");

            send(event("D-1", "InvoiceExpired", "INV-1"))
                    .andExpect(jsonPath("$.result").value("REFUND_UNDERPAID"));

            assertEquals(OrderStatus.PENDING, statusOf(order));
            assertEquals(RefundReason.UNDERPAID, refundsOf(order).get(0).getReason());
        }
    }

    // ---- Attacks and broken requests -------------------------------------------------------------

    @Nested
    class AttacksAndBrokenRequests {

        @Test
        void wrongSecretIs401WithNoDetailsAndChangesNothing() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            String body = event("D-1", "InvoiceSettled", "INV-1");

            send(body, sign(body, "attacker-guess"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").doesNotExist());

            assertEquals(OrderStatus.PENDING, statusOf(order));
            assertEquals(0, deliveryRepository.count());
            BTCPAY.verify(0, getRequestedFor(urlEqualTo("/api/v1/invoices/INV-1")));
        }

        @Test
        void missingSignatureIs401() throws Exception {
            send(event("D-1", "InvoiceSettled", "INV-1"), null).andExpect(status().isUnauthorized());
        }

        @Test
        void editedMessageWithARealSignatureIs401() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-2");
            String real = event("D-1", "InvoiceSettled", "INV-1");
            String edited = real.replace("INV-1", "INV-2");

            send(edited, sign(real, SECRET)).andExpect(status().isUnauthorized());
            assertEquals(OrderStatus.PENDING, statusOf(order));
        }

        @Test
        void tooLargeBodyIs413() throws Exception {
            String huge = "{\"padding\":\"" + "x".repeat(3000) + "\"}";
            send(huge).andExpect(status().isContentTooLarge());
        }

        @Test
        void signedButUnreadableIs400() throws Exception {
            send("this is not json").andExpect(status().isBadRequest());
        }

        @Test
        void eventTypesWeDontNeedAreIgnored() throws Exception {
            send(event("D-1", "InvoiceCreated", "INV-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("IGNORED_EVENT_TYPE"));
            assertEquals(0, deliveryRepository.count());
        }

        @Test
        void anotherStoresInvoiceIsIgnored() throws Exception {
            send(eventJson("D-1", null, false, "InvoiceSettled", "OTHER-STORE", "INV-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("OTHER_STORE"));
        }

        @Test
        void unknownInvoiceIs200WithAReceiptForAPersonToCheck() throws Exception {
            send(event("D-1", "InvoiceSettled", "INV-NOBODY"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result").value("UNKNOWN_INVOICE"));
            assertTrue(deliveryRepository.existsByProviderAndEventId("BTCPAY", "D-1"));
        }
    }

    // ---- Something is down -----------------------------------------------------------------------

    @Nested
    class Outages {

        @Test
        void btcPayDownGives503SavesNothingAndTheRetryWorks() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/INV-1")).willReturn(aResponse().withStatus(500)));
            String body = event("D-1", "InvoiceSettled", "INV-1");

            send(body).andExpect(status().isServiceUnavailable());
            assertEquals(OrderStatus.PENDING, statusOf(order));
            assertFalse(deliveryRepository.existsByProviderAndEventId("BTCPAY", "D-1"),
                    "no receipt, so BTCPay's resend will be processed");

            // BTCPay is back and sends the same event again.
            btcPaySays("INV-1", "Settled", "None");
            send(body).andExpect(jsonPath("$.result").value("ORDER_PAID"));
            assertEquals(OrderStatus.PAID, statusOf(order));
        }

        @Test
        void slowBtcPayAlsoGives503() throws Exception {
            Order order = newOrder();
            newInvoice(order, "INV-1");
            BTCPAY.stubFor(WireMock.get(urlEqualTo("/api/v1/invoices/INV-1"))
                    .willReturn(okJson("{}").withFixedDelay(1500))); // read timeout is 1 s

            send(event("D-1", "InvoiceSettled", "INV-1")).andExpect(status().isServiceUnavailable());
            assertEquals(OrderStatus.PENDING, statusOf(order));
        }
    }

    @Test
    void anyOrderIdInTheMessageIsIgnored() throws Exception {
        // We find the order through OUR invoice table, never through anything the message claims.
        Order order = newOrder();
        newInvoice(order, "INV-1");
        Order other = newOrder();
        btcPaySays("INV-1", "Settled", "None");
        String body = event("D-1", "InvoiceSettled", "INV-1")
                .replace("\"webhookId\"", "\"metadata\": {\"orderId\": \"" + other.getId() + "\"}, \"webhookId\"");

        send(body).andExpect(jsonPath("$.result").value("ORDER_PAID"));

        assertEquals(OrderStatus.PAID, statusOf(order));
        assertEquals(OrderStatus.PENDING, statusOf(other));
    }
}
