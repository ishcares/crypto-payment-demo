package com.ishita.payment.gateway.btcpay;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.ishita.payment.config.BtcPayProperties;
import com.ishita.payment.gateway.CreateInvoiceCommand;
import com.ishita.payment.gateway.GatewayAdditionalStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.gateway.GatewayPayment;
import com.ishita.payment.gateway.GatewayPaymentStatus;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.gateway.PaymentGatewayTimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the BTCPay client against WireMock: a small fake HTTP server where WE decide what
 * "BTCPay" answers. That lets us test the hard cases (errors, slowness, strange answers)
 * that a real BTCPay would almost never produce on demand. No Spring, no database.
 */
class BtcPayGatewayTest {

    private static final String STORE_ID = "STORE-1";
    private static final String API_KEY = "test-api-key";
    private static final long EXPIRES_EPOCH_SECONDS = 1_765_000_000L;

    private static WireMockServer btcpay;
    private BtcPayGateway gateway;

    @BeforeAll
    static void startFakeBtcPay() {
        btcpay = new WireMockServer(wireMockConfig().dynamicPort());
        btcpay.start();
    }

    @AfterAll
    static void stopFakeBtcPay() {
        btcpay.stop();
    }

    @BeforeEach
    void setUp() {
        btcpay.resetAll();
        // Short read timeout so the "slow BTCPay" test runs fast.
        gateway = new BtcPayGateway(properties(btcpay.baseUrl()));
    }

    private static BtcPayProperties properties(String baseUrl) {
        return new BtcPayProperties(baseUrl, API_KEY, STORE_ID, Duration.ofSeconds(2), Duration.ofMillis(500), 15);
    }

    /** A BTCPay "InvoiceData" JSON answer, with only the fields we read plus one we ignore. */
    private static String invoiceJson(String id, String storeId, String status) {
        return """
                {"id": "%s", "storeId": "%s", "checkoutLink": "https://btcpay.test/i/%s",
                 "status": "%s", "additionalStatus": "None",
                 "createdTime": 1764999100, "expirationTime": %d,
                 "amount": "49.99", "currency": "USD", "someFieldWeIgnore": true}
                """.formatted(id, storeId, id, status, EXPIRES_EPOCH_SECONDS);
    }

    private static CreateInvoiceCommand command() {
        return new CreateInvoiceCommand(UUID.fromString("11111111-2222-3333-4444-555555555555"),
                new BigDecimal("49.99"), "USD", "Pro plan");
    }

    private void createInvoiceAnswers(com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder response) {
        btcpay.stubFor(post(urlEqualTo("/api/v1/stores/" + STORE_ID + "/invoices")).willReturn(response));
    }

    // ---- Happy path --------------------------------------------------------------------------

    @Test
    void createInvoiceSendsWhatBtcPayExpects() {
        createInvoiceAnswers(okJson(invoiceJson("INV-1", STORE_ID, "New")));

        gateway.createInvoice(command());

        btcpay.verify(postRequestedFor(urlEqualTo("/api/v1/stores/STORE-1/invoices"))
                .withHeader("Authorization", equalTo("token " + API_KEY))
                .withRequestBody(matchingJsonPath("$.amount", equalTo("49.99")))      // a string
                .withRequestBody(matchingJsonPath("$.currency", equalTo("USD")))
                .withRequestBody(matchingJsonPath("$.metadata.orderId",
                        equalTo("11111111-2222-3333-4444-555555555555")))
                .withRequestBody(matchingJsonPath("$.metadata.itemDesc", equalTo("Pro plan")))
                .withRequestBody(matchingJsonPath("$.checkout.expirationMinutes", equalTo("15"))));
    }

    @Test
    void createInvoiceTranslatesBtcPayAnswer() {
        createInvoiceAnswers(okJson(invoiceJson("INV-1", STORE_ID, "New")));

        GatewayInvoice invoice = gateway.createInvoice(command());

        assertEquals("INV-1", invoice.invoiceId());
        assertEquals("https://btcpay.test/i/INV-1", invoice.checkoutLink());
        assertEquals(GatewayInvoiceStatus.NEW, invoice.status());
        // BTCPay sends SECONDS. Reading them as milliseconds would put the expiry in January 1970.
        assertEquals(Instant.ofEpochSecond(EXPIRES_EPOCH_SECONDS), invoice.expiresAt());
    }

    @ParameterizedTest
    @CsvSource({"New, NEW", "Processing, PROCESSING", "Settled, SETTLED", "Expired, EXPIRED", "Invalid, INVALID"})
    void getInvoiceMapsEveryBtcPayStatus(String btcPayStatus, GatewayInvoiceStatus expected) {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1"))
                .willReturn(okJson(invoiceJson("INV-1", STORE_ID, btcPayStatus))));

        assertEquals(expected, gateway.getInvoice("INV-1").status());
    }

    // ---- Strange answers: refuse rather than guess -------------------------------------------

    @Test
    void unknownStatusIsRejected() {
        createInvoiceAnswers(okJson(invoiceJson("INV-1", STORE_ID, "AlmostPaid")));
        assertThrows(PaymentGatewayException.class, () -> gateway.createInvoice(command()));
    }

    @Test
    void invoiceFromAnotherStoreIsRejected() {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-9"))
                .willReturn(okJson(invoiceJson("INV-9", "SOMEONE-ELSES-STORE", "Settled"))));

        assertThrows(PaymentGatewayException.class, () -> gateway.getInvoice("INV-9"));
    }

    @Test
    void incompleteInvoiceIsRejected() {
        createInvoiceAnswers(okJson("""
                {"id": "INV-1", "storeId": "STORE-1", "status": "New", "expirationTime": 1765000000}
                """)); // no checkoutLink: the customer couldn't pay it
        assertThrows(PaymentGatewayException.class, () -> gateway.createInvoice(command()));
    }

    @Test
    void unreadableAnswerIsRejected() {
        createInvoiceAnswers(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody("this is not json"));
        assertThrows(PaymentGatewayException.class, () -> gateway.createInvoice(command()));
    }

    // ---- Failures --------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 500, 503})
    void btcPayErrorStatusBecomesGatewayError(int httpStatus) {
        createInvoiceAnswers(aResponse().withStatus(httpStatus));

        PaymentGatewayException e = assertThrows(PaymentGatewayException.class, () -> gateway.createInvoice(command()));
        assertFalse(e instanceof PaymentGatewayTimeoutException, "an error answer is a 502 case, not 504");
    }

    @Test
    void slowBtcPayBecomesTimeout() {
        // Answers after 1.5 s, but we only wait 0.5 s.
        createInvoiceAnswers(okJson(invoiceJson("INV-1", STORE_ID, "New")).withFixedDelay(1500));

        assertThrows(PaymentGatewayTimeoutException.class, () -> gateway.createInvoice(command()));
    }

    @Test
    void unreachableBtcPayIsAGatewayErrorNotATimeout() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort(); // free port; nothing listens once the socket closes
        }
        BtcPayGateway unreachable = new BtcPayGateway(properties("http://localhost:" + closedPort));

        PaymentGatewayException e = assertThrows(PaymentGatewayException.class,
                () -> unreachable.createInvoice(command()));
        assertFalse(e instanceof PaymentGatewayTimeoutException, "unreachable is a 502 case, not 504");
    }

    @Test
    void missingConfigurationIsReportedClearly() {
        BtcPayGateway notConfigured = new BtcPayGateway(new BtcPayProperties(null, null, null, null, null, null));

        assertThrows(PaymentGatewayNotConfiguredException.class, () -> notConfigured.createInvoice(command()));
    }

    @Test
    void apiKeyNeverAppearsInToString() {
        assertFalse(properties(btcpay.baseUrl()).toString().contains(API_KEY));
        assertTrue(properties(btcpay.baseUrl()).toString().contains("****"));
    }

    // ---- Late payments and payment details -------------------------------------------------------

    private static String invoiceJsonWithAdditionalStatus(String status, String additionalStatus) {
        return """
                {"id": "INV-1", "storeId": "%s", "checkoutLink": "https://btcpay.test/i/INV-1",
                 "status": "%s", "additionalStatus": "%s", "expirationTime": %d}
                """.formatted(STORE_ID, status, additionalStatus, EXPIRES_EPOCH_SECONDS);
    }

    @ParameterizedTest
    @CsvSource({"None, NONE", "PaidLate, PAID_LATE", "PaidPartial, PAID_PARTIAL", "PaidOver, PAID_OVER",
            "Marked, MARKED", "Invalid, INVALID"})
    void getInvoiceMapsEveryAdditionalStatus(String btcPayValue, GatewayAdditionalStatus expected) {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1"))
                .willReturn(okJson(invoiceJsonWithAdditionalStatus("Expired", btcPayValue))));

        assertEquals(expected, gateway.getInvoice("INV-1").additionalStatus());
    }

    @Test
    void latePaymentStaysExpiredWithPaidLate() {
        // How BTCPay really reports money that arrived after expiry: NOT "Settled".
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1"))
                .willReturn(okJson(invoiceJsonWithAdditionalStatus("Expired", "PaidLate"))));

        GatewayInvoice invoice = gateway.getInvoice("INV-1");
        assertEquals(GatewayInvoiceStatus.EXPIRED, invoice.status());
        assertEquals(GatewayAdditionalStatus.PAID_LATE, invoice.additionalStatus());
    }

    @Test
    void unknownAdditionalStatusIsRejected() {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1"))
                .willReturn(okJson(invoiceJsonWithAdditionalStatus("Expired", "PaidSomehow"))));

        assertThrows(PaymentGatewayException.class, () -> gateway.getInvoice("INV-1"));
    }

    @Test
    void getPaymentsReadsEveryPaymentOfEveryMethod() {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1/payment-methods")).willReturn(okJson("""
                [
                  {"paymentMethodId": "BTC-CHAIN", "amount": "0.0005", "someFieldWeIgnore": 1,
                   "payments": [
                     {"id": "tx1-0", "receivedDate": 1765000100, "value": "0.0003", "status": "Settled"},
                     {"id": "tx2-0", "receivedDate": 1765000200, "value": "0.0002", "status": "Processing"}
                   ]},
                  {"paymentMethodId": "BTC-LN", "payments": []}
                ]
                """)));

        List<GatewayPayment> payments = gateway.getPayments("INV-1");

        assertEquals(2, payments.size());
        assertEquals(new GatewayPayment("tx1-0", Instant.ofEpochSecond(1765000100), GatewayPaymentStatus.SETTLED),
                payments.get(0));
        assertEquals(GatewayPaymentStatus.PROCESSING, payments.get(1).status());
    }

    @Test
    void paymentWithoutReceivedDateIsRejected() {
        // Without the time we can't judge the late-payment window: refuse rather than guess.
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1/payment-methods")).willReturn(okJson("""
                [{"paymentMethodId": "BTC-CHAIN", "payments": [{"id": "tx1-0", "status": "Settled"}]}]
                """)));

        assertThrows(PaymentGatewayException.class, () -> gateway.getPayments("INV-1"));
    }

    @Test
    void unknownPaymentStatusIsRejected() {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1/payment-methods")).willReturn(okJson("""
                [{"paymentMethodId": "BTC-CHAIN",
                  "payments": [{"id": "tx1-0", "receivedDate": 1765000100, "status": "Maybe"}]}]
                """)));

        assertThrows(PaymentGatewayException.class, () -> gateway.getPayments("INV-1"));
    }

    @Test
    void getPaymentsFailureBecomesGatewayError() {
        btcpay.stubFor(get(urlEqualTo("/api/v1/invoices/INV-1/payment-methods")).willReturn(aResponse().withStatus(500)));

        assertThrows(PaymentGatewayException.class, () -> gateway.getPayments("INV-1"));
    }
}
