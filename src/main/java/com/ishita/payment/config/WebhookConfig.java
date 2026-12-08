package com.ishita.payment.config;

import com.ishita.payment.gateway.btcpay.BtcPayWebhookSignatureVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebhookConfig {

    private static final Logger log = LoggerFactory.getLogger(WebhookConfig.class);

    @Bean
    public BtcPayWebhookSignatureVerifier btcPayWebhookSignatureVerifier(BtcPayWebhookProperties properties) {
        if (!properties.hasSecret()) {
            // Said once at startup, so a missing setting is easy to spot in the logs.
            log.warn("BTCPAY_WEBHOOK_SECRET is not set: every BTCPay webhook will be rejected with 401.");
        }
        return new BtcPayWebhookSignatureVerifier(properties.secret());
    }
}
