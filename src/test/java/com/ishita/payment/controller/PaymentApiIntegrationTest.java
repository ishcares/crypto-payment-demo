package com.ishita.payment.controller;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.ishita.payment.service.PaymentService;
import com.ishita.payment.service.PaymentService.PaymentRequestResult;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import com.github.tomakehurst.wiremock.client.WireMock;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole payment request, end to end: HTTP -> controller -> service -> real PostgreSQL,
 * with WireMock playing BTCPay. Only BTCPay is fake; everything else is real.
 */
@AutoConfigureMockMvc
class PaymentApiIntegrationTest extends AbstractIntegrationTest {

    private static final String STORE_ID = "STORE-IT";
    private static final String CREATE_URL = "/api/v1/stores/" + STORE_ID + "/invoices";

    private static final WireMockServer BTCPAY = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        BTCPAY.start();
    }

    /** Point the app at the fake BTCPay. Short read timeout so the 504 test is fast. */
    @DynamicPropertySource
    static void btcPaySettings(DynamicPropertyRegistry registry) {
        registry.add("btcpay.base-url", BTCPAY::baseUrl);
        registry.add("btcpay.api-key", () -> "it-api-key");
        registry.add("btcpay.store-id", () -> STORE_ID);
        registry.add("btcpay.read-timeout", () -> "1s");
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
    private PaymentService paymentService;

    @BeforeEach
    void reset() {
        BTCPAY.resetAll();
        invoiceRepository.deleteAll();
        orderRepository.deleteAll();
    }

    private static ResponseDefinitionBuilder btcPayInvoice(String invoiceId) {
        long expires = Instant.now().plus(15, ChronoUnit.MINUTES).getEpochSecond();
        return okJson("""
                {"id": "%s", "storeId": "%s", "checkoutLink": "https://btcpay.test/i/%s",
                 "status": "New", "additionalStatus": "None", "expirationTime": %d}
                """.formatted(invoiceId, STORE_ID, invoiceId, expires));
    }

    private UUID createOrder() throws Exception {
        String body = mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 49.99, "currency": "USD"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    @Test
    void firstRequestCreatesInvoiceSecondReusesIt() throws Exception {
        BTCPAY.stubFor(WireMock.post(urlEqualTo(CREATE_URL)).willReturn(btcPayInvoice("INV-A")));
        UUID orderId = createOrder();

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.invoiceId").value("INV-A"))
                .andExpect(jsonPath("$.checkoutLink").value("https://btcpay.test/i/INV-A"));

        // Customer clicks "Pay" again: same invoice, no second call to BTCPay.
        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceId").value("INV-A"));

        BTCPAY.verify(1, postRequestedFor(urlEqualTo(CREATE_URL)));
        assertEquals(1, invoiceRepository.findByOrder_IdOrderByCreatedAtDesc(orderId).size());
    }

    @Test
    void paidOrderGets409() throws Exception {
        UUID orderId = createOrder();
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.markPaid();
        orderRepository.save(order);

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isConflict());

        BTCPAY.verify(0, postRequestedFor(urlEqualTo(CREATE_URL)));
    }

    @Test
    void btcPayErrorGives502AndSavesNothing() throws Exception {
        BTCPAY.stubFor(WireMock.post(urlEqualTo(CREATE_URL)).willReturn(aResponse().withStatus(500)));
        UUID orderId = createOrder();

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isBadGateway());

        assertEquals(0, invoiceRepository.count());
    }

    @Test
    void slowBtcPayGives504AndSavesNothing() throws Exception {
        BTCPAY.stubFor(WireMock.post(urlEqualTo(CREATE_URL)).willReturn(btcPayInvoice("INV-SLOW").withFixedDelay(2500)));
        UUID orderId = createOrder();

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isGatewayTimeout());

        assertEquals(0, invoiceRepository.count());
    }

    /**
     * The order lock, proven with two real threads hitting the same order at the same moment.
     * BTCPay answers slowly (400 ms) so the two requests really overlap.
     * Without the lock, both would see "no invoice yet" and BTCPay would be called twice.
     */
    @Test
    void twoSimultaneousRequestsCreateOnlyOneInvoice() throws Exception {
        BTCPAY.stubFor(WireMock.post(urlEqualTo(CREATE_URL)).willReturn(btcPayInvoice("INV-ONCE").withFixedDelay(400)));
        UUID orderId = createOrder();

        CountDownLatch startTogether = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<PaymentRequestResult> first = pool.submit(() -> {
                startTogether.await();
                return paymentService.requestPayment(orderId);
            });
            Future<PaymentRequestResult> second = pool.submit(() -> {
                startTogether.await();
                return paymentService.requestPayment(orderId);
            });
            startTogether.countDown(); // go!

            List<PaymentRequestResult> results = List.of(first.get(), second.get());

            BTCPAY.verify(1, postRequestedFor(urlEqualTo(CREATE_URL)));
            assertEquals(1, invoiceRepository.count());
            assertEquals("INV-ONCE", results.get(0).invoice().getProviderInvoiceId());
            assertEquals("INV-ONCE", results.get(1).invoice().getProviderInvoiceId());
            // Exactly one of them created it; the other waited for the lock, then reused it.
            assertNotEquals(results.get(0).created(), results.get(1).created());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void amountSentToBtcPayMatchesTheOrder() throws Exception {
        BTCPAY.stubFor(WireMock.post(urlEqualTo(CREATE_URL)).willReturn(btcPayInvoice("INV-AMT")));
        UUID orderId = createOrder();

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(49.99));

        assertEquals(0, new BigDecimal("49.99").compareTo(
                invoiceRepository.findByOrder_IdOrderByCreatedAtDesc(orderId).get(0).getAmount()));
    }
}
