package com.ishita.payment.gateway;

/**
 * The payment provider could not do what we asked: it's down, too slow, or
 * rejected the request.
 *
 * One exception type for every provider, so callers handle "the gateway failed"
 * in one place
 * without caring whether it was BTCPay or someone else. The API reports it as
 * 502 Bad Gateway.
 */
public class PaymentGatewayException extends RuntimeException {

    public PaymentGatewayException(String message) {
        super(message);
    }

    public PaymentGatewayException(String message, Throwable cause) {
        super(message, cause);
    }
}
 