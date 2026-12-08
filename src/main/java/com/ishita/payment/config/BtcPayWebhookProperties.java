package com.ishita.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Settings for receiving BTCPay webhooks ("btcpay.webhook.*").
 *
 * @param secret      the secret BTCPay signs each webhook with. Comes ONLY from the
 *                    BTCPAY_WEBHOOK_SECRET environment variable. Missing = every webhook is
 *                    rejected (401), never accepted
 * @param maxBodySize webhook messages are small JSON; bigger requests are refused (413) so nobody
 *                    can fill our memory
 */
@ConfigurationProperties(prefix = "btcpay.webhook")
public record BtcPayWebhookProperties(String secret, DataSize maxBodySize) {

    public BtcPayWebhookProperties {
        maxBodySize = maxBodySize == null ? DataSize.ofKilobytes(64) : maxBodySize;
    }

    public boolean hasSecret() {
        return secret != null && !secret.isBlank();
    }

    /** Never print the secret, even if this object is logged. */
    @Override
    public String toString() {
        return "BtcPayWebhookProperties[secret=" + (hasSecret() ? "****" : "<missing>")
                + ", maxBodySize=" + maxBodySize + "]";
    }
}
