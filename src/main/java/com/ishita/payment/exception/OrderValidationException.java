package com.ishita.payment.exception;

/**
 * Bad input when creating an order. A dedicated type (instead of IllegalArgumentException)
 * lets the API layer map exactly these errors to HTTP 400 without also catching
 * IllegalArgumentExceptions thrown by bugs or libraries.
 */
public class OrderValidationException extends RuntimeException {

    public OrderValidationException(String message) {
        super(message);
    }

    public OrderValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
