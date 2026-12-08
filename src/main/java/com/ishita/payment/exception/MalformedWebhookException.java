package com.ishita.payment.exception;

/** Correctly signed, but we can't read it. A bug on one side; resending won't fix it by itself. */
public class MalformedWebhookException extends RuntimeException {

    public MalformedWebhookException(String message) {
        super(message);
    }

    public MalformedWebhookException(String message, Throwable cause) {
        super(message, cause);
    }
}
