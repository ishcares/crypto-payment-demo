package com.ishita.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Settings for talking to BTCPay Server ("btcpay.*" in application.properties).
 *
 * The secret values (API key, store id) are NEVER written in code or committed files: they come
 * from environment variables (BTCPAY_API_KEY, BTCPAY_STORE_ID, BTCPAY_URL). On a client's server
 * they are set by the client, so the developer never needs to see the merchant's keys.
 *
 * If they are missing, the app still starts (the order API works without BTCPay); only payment
 * requests fail, with 503 "payments not enabled".
 *
 * @param baseUrl                  e.g. https://btcpay.example.com
 * @param apiKey                   BTCPay API key (Account > Manage account > API keys); needs
 *                                 "btcpay.store.cancreateinvoice" and "btcpay.store.canviewinvoices"
 * @param storeId                  the BTCPay store that receives the payments
 * @param connectTimeout           how long to wait to reach BTCPay at all (fail fast: 502)
 * @param readTimeout              how long to wait for BTCPay's reply once connected (too slow: 504)
 * @param invoiceExpirationMinutes how long the customer has to pay one invoice
 */
@ConfigurationProperties(prefix = "btcpay")
public record BtcPayProperties(
        String baseUrl,
        String apiKey,
        String storeId,
        Duration connectTimeout,
        Duration readTimeout,
        Integer invoiceExpirationMinutes) {

    public BtcPayProperties {
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(10) : readTimeout;
        invoiceExpirationMinutes = invoiceExpirationMinutes == null ? 15 : invoiceExpirationMinutes;
    }

    public boolean isConfigured() {
        return notBlank(baseUrl) && notBlank(apiKey) && notBlank(storeId);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Records print all their fields in toString(). If this object were ever logged, the API key
     * would end up in the log files, so mask it.
     */
    @Override
    public String toString() {
        return "BtcPayProperties[baseUrl=" + baseUrl + ", apiKey=" + (notBlank(apiKey) ? "****" : "<missing>")
                + ", storeId=" + storeId + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout
                + ", invoiceExpirationMinutes=" + invoiceExpirationMinutes + "]";
    }
}
