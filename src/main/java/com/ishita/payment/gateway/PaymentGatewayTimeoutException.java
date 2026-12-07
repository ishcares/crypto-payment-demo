package com.ishita.payment.gateway;

/**
 * The provider was reached but did not answer in time (becomes HTTP 504 Gateway Timeout).
 * A subclass, so code that only cares "did the gateway fail?" can still catch PaymentGatewayException.
 */
public class PaymentGatewayTimeoutException extends PaymentGatewayException {

    public PaymentGatewayTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
