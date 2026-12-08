package com.ishita.payment.gateway.btcpay;

import com.ishita.payment.config.BtcPayProperties;
import com.ishita.payment.gateway.CreateInvoiceCommand;
import com.ishita.payment.gateway.GatewayAdditionalStatus;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.gateway.GatewayPayment;
import com.ishita.payment.gateway.GatewayPaymentStatus;
import com.ishita.payment.gateway.PaymentGateway;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.gateway.PaymentGatewayTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * PaymentGateway implementation for BTCPay Server's Greenfield API.
 *
 * Its whole job: translate between our neutral gateway types and BTCPay's HTTP API,
 * and turn every way BTCPay can fail into one of our exceptions:
 *  - BTCPay answered with an error, or couldn't be reached -> PaymentGatewayException (502)
 *  - BTCPay was reached but too slow to answer              -> PaymentGatewayTimeoutException (504)
 *
 * No automatic retries: if BTCPay created an invoice but its reply got lost, a retry would
 * create a second one. PaymentService already handles the customer simply clicking again.
 */
@Component
public class BtcPayGateway implements PaymentGateway {

    public static final String PROVIDER_NAME = "BTCPAY";

    private static final Logger log = LoggerFactory.getLogger(BtcPayGateway.class);

    private final BtcPayProperties properties;
    private final RestClient restClient; // null when BTCPay isn't configured

    public BtcPayGateway(BtcPayProperties properties) {
        this.properties = properties;
        this.restClient = properties.isConfigured() ? buildRestClient(properties) : null;
        if (restClient == null) {
            log.warn("BTCPay is not configured (BTCPAY_URL / BTCPAY_API_KEY / BTCPAY_STORE_ID). "
                    + "The order API works, but payment requests will answer 503.");
        }
    }

    private static RestClient buildRestClient(BtcPayProperties properties) {
        // Java's built-in HTTP client. Connect timeout = time to reach the server at all.
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                // Plain HTTP/1.1. By default Java tries to upgrade to HTTP/2, and on http:// URLs
                // that upgrade can be cancelled by servers and proxies ("RST_STREAM"). One small
                // JSON call per request gains nothing from HTTP/2.
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        // Read timeout = time to wait for the reply once the request is sent.
        requestFactory.setReadTimeout(properties.readTimeout());

        return RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(properties.baseUrl())
                // BTCPay's API key format: "Authorization: token <key>"
                .defaultHeader(HttpHeaders.AUTHORIZATION, "token " + properties.apiKey())
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public String name() {
        return PROVIDER_NAME;
    }

    @Override
    public GatewayInvoice createInvoice(CreateInvoiceCommand command) {
        RestClient client = requireConfigured();
        BtcPayCreateInvoiceRequest body = new BtcPayCreateInvoiceRequest(
                command.amount().toPlainString(),
                command.currency(),
                new BtcPayCreateInvoiceRequest.Metadata(command.orderId().toString(), command.description()),
                new BtcPayCreateInvoiceRequest.Checkout(properties.invoiceExpirationMinutes()));

        BtcPayInvoiceResponse response = call("create invoice", () -> client.post()
                .uri("/api/v1/stores/{storeId}/invoices", properties.storeId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(BtcPayInvoiceResponse.class));

        return toGatewayInvoice(response);
    }

    @Override
    public GatewayInvoice getInvoice(String invoiceId) {
        RestClient client = requireConfigured();
        // Note: this BTCPay endpoint has no store id in the path ...
        BtcPayInvoiceResponse response = call("get invoice", () -> client.get()
                .uri("/api/v1/invoices/{invoiceId}", invoiceId)
                .retrieve()
                .body(BtcPayInvoiceResponse.class));
        return toGatewayInvoice(response);
    }

    @Override
    public List<GatewayPayment> getPayments(String invoiceId) {
        RestClient client = requireConfigured();
        List<BtcPayPaymentMethodResponse> methods = call("get invoice payments", () -> client.get()
                .uri("/api/v1/invoices/{invoiceId}/payment-methods", invoiceId)
                .retrieve()
                .body(new ParameterizedTypeReference<List<BtcPayPaymentMethodResponse>>() {
                }));
        if (methods == null) {
            throw new PaymentGatewayException("BTCPay returned no payment methods for invoice " + invoiceId);
        }

        List<GatewayPayment> payments = new ArrayList<>();
        for (BtcPayPaymentMethodResponse method : methods) {
            if (method.payments() == null) {
                continue;
            }
            for (BtcPayPaymentMethodResponse.Payment payment : method.payments()) {
                if (payment == null || isBlank(payment.id()) || payment.receivedDate() == null
                        || isBlank(payment.status())) {
                    throw new PaymentGatewayException("BTCPay returned an incomplete payment for invoice " + invoiceId);
                }
                payments.add(new GatewayPayment(payment.id(),
                        Instant.ofEpochSecond(payment.receivedDate()), // seconds, not milliseconds
                        mapPaymentStatus(payment.status())));
            }
        }
        return payments;
    }

    private RestClient requireConfigured() {
        if (restClient == null) {
            throw new PaymentGatewayNotConfiguredException("BTCPay is not configured");
        }
        return restClient;
    }

    /** Runs one HTTP call and converts every failure into our own exception types. */
    private <T> T call(String action, Supplier<T> httpCall) {
        try {
            return httpCall.get();
        } catch (RestClientResponseException e) {
            // BTCPay answered, but with an error status (400 bad request, 403 wrong key, 500 ...).
            // Log the status for us; never the API key or the request body.
            log.warn("BTCPay {} failed with HTTP {}", action, e.getStatusCode().value());
            throw new PaymentGatewayException(
                    "BTCPay " + action + " failed with HTTP " + e.getStatusCode().value(), e);
        } catch (ResourceAccessException e) {
            // No usable answer at all: connection refused, DNS failure, or a timeout.
            if (isReadTimeout(e)) {
                log.warn("BTCPay {} timed out after {}", action, properties.readTimeout());
                throw new PaymentGatewayTimeoutException("BTCPay " + action + " timed out", e);
            }
            log.warn("BTCPay {} failed: BTCPay unreachable ({})", action, e.getMessage());
            throw new PaymentGatewayException("BTCPay unreachable during " + action, e);
        } catch (RestClientException e) {
            // Answered 2xx, but the body couldn't be read.
            log.warn("BTCPay {} returned an unreadable response", action);
            throw new PaymentGatewayException("BTCPay " + action + " returned an unreadable response", e);
        }
    }

    /**
     * Was this a "reached BTCPay, but it didn't answer in time" failure (504)?
     * A CONNECT timeout means we never reached BTCPay at all, which counts as unreachable (502).
     */
    private static boolean isReadTimeout(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /** Translate BTCPay's answer into our neutral GatewayInvoice, refusing anything incomplete. */
    private GatewayInvoice toGatewayInvoice(BtcPayInvoiceResponse response) {
        if (response == null || isBlank(response.id()) || isBlank(response.checkoutLink())
                || response.expirationTime() == null || isBlank(response.status())) {
            throw new PaymentGatewayException("BTCPay returned an incomplete invoice");
        }
        // ... so we check the invoice really belongs to OUR store. An API key can have access to
        // several stores; we must never act on another store's invoice.
        if (response.storeId() != null && !response.storeId().equals(properties.storeId())) {
            throw new PaymentGatewayException("BTCPay invoice " + response.id() + " belongs to another store");
        }
        return new GatewayInvoice(
                response.id(),
                response.checkoutLink(),
                mapStatus(response.status()),
                Instant.ofEpochSecond(response.expirationTime()), // seconds, not milliseconds
                mapAdditionalStatus(response.additionalStatus()));
    }

    private static GatewayInvoiceStatus mapStatus(String btcPayStatus) {
        return switch (btcPayStatus) {
            case "New" -> GatewayInvoiceStatus.NEW;
            case "Processing" -> GatewayInvoiceStatus.PROCESSING;
            case "Settled" -> GatewayInvoiceStatus.SETTLED;
            case "Expired" -> GatewayInvoiceStatus.EXPIRED;
            case "Invalid" -> GatewayInvoiceStatus.INVALID;
            // Never guess on money: an unknown status is an error, not "probably paid".
            default -> throw new PaymentGatewayException("Unknown BTCPay invoice status: " + btcPayStatus);
        };
    }

    /**
     * BTCPay's extra detail, e.g. "PaidLate": the invoice expired, then the full amount arrived.
     * Missing means nothing special. An unknown value is an error: we never guess on money.
     */
    private static GatewayAdditionalStatus mapAdditionalStatus(String additionalStatus) {
        if (isBlank(additionalStatus)) {
            return GatewayAdditionalStatus.NONE;
        }
        return switch (additionalStatus) {
            case "None" -> GatewayAdditionalStatus.NONE;
            case "PaidLate" -> GatewayAdditionalStatus.PAID_LATE;
            case "PaidPartial" -> GatewayAdditionalStatus.PAID_PARTIAL;
            case "PaidOver" -> GatewayAdditionalStatus.PAID_OVER;
            case "Marked" -> GatewayAdditionalStatus.MARKED;
            case "Invalid" -> GatewayAdditionalStatus.INVALID;
            default -> throw new PaymentGatewayException("Unknown BTCPay additional status: " + additionalStatus);
        };
    }

    private static GatewayPaymentStatus mapPaymentStatus(String paymentStatus) {
        return switch (paymentStatus) {
            case "Processing" -> GatewayPaymentStatus.PROCESSING;
            case "Settled" -> GatewayPaymentStatus.SETTLED;
            case "Invalid" -> GatewayPaymentStatus.INVALID;
            default -> throw new PaymentGatewayException("Unknown BTCPay payment status: " + paymentStatus);
        };
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
