package com.ishita.payment.gateway;

/**
 * Payments can't work because the gateway settings (URL, API key, store) are missing.
 * That is OUR configuration problem, not the provider's, so it is NOT a 502:
 * it becomes HTTP 503 "payments not enabled on this server".
 */
public class PaymentGatewayNotConfiguredException extends PaymentGatewayException {

    public PaymentGatewayNotConfiguredException(String message) {
        super(message);
    }
}
