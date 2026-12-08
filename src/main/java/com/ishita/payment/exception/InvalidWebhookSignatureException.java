package com.ishita.payment.exception;

/** The webhook's signature is missing or wrong: it did not come from our payment provider. */
public class InvalidWebhookSignatureException extends RuntimeException {

    public InvalidWebhookSignatureException() {
        super("Invalid webhook signature");
    }
}
