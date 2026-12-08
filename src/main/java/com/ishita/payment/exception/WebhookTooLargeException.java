package com.ishita.payment.exception;

/** The request body is bigger than any real webhook message. */
public class WebhookTooLargeException extends RuntimeException {

    public WebhookTooLargeException(long limitBytes) {
        super("Webhook body larger than " + limitBytes + " bytes");
    }
}
