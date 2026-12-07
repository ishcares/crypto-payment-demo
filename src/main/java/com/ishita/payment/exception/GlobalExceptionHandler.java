package com.ishita.payment.exception;

import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.gateway.PaymentGatewayTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns exceptions into consistent JSON error responses, using the standard "Problem Details"
 * format (RFC 9457): { "type", "title", "status", "detail", "instance", ... }.
 *
 * Extending ResponseEntityExceptionHandler means Spring's own errors (malformed JSON, wrong
 * HTTP method, a path id that isn't a UUID, unknown URL ...) also come back in this format,
 * with the right 4xx code.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(OrderValidationException.class)
    public ProblemDetail handleOrderValidation(OrderValidationException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid order", e.getMessage());
    }

    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail handleNotFound(OrderNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Order not found", e.getMessage());
    }

    /** 409 Conflict: the request was valid, but clashes with the order's current state. */
    @ExceptionHandler(InvalidStatusTransitionException.class)
    public ProblemDetail handleInvalidTransition(InvalidStatusTransitionException e) {
        return problem(HttpStatus.CONFLICT, "Invalid status transition", e.getMessage());
    }

    /** The order exists but isn't PENDING, so it can't be paid. */
    @ExceptionHandler(OrderNotPayableException.class)
    public ProblemDetail handleNotPayable(OrderNotPayableException e) {
        return problem(HttpStatus.CONFLICT, "Order cannot be paid", e.getMessage());
    }

    // ---- Payment gateway failures ----------------------------------------------------------
    // Spring picks the MOST SPECIFIC handler: a timeout goes to the 504 handler even though it is
    // also a PaymentGatewayException. The real reason is logged for us; the client only gets
    // a friendly message, never BTCPay's internal error text.

    /** 504: BTCPay was reached but didn't answer in time. */
    @ExceptionHandler(PaymentGatewayTimeoutException.class)
    public ProblemDetail handleGatewayTimeout(PaymentGatewayTimeoutException e) {
        log.warn("Payment gateway timeout: {}", e.getMessage());
        return problem(HttpStatus.GATEWAY_TIMEOUT, "Payment provider timeout",
                "The payment provider took too long to respond. Please try again.");
    }

    /** 503: our own configuration is missing, so this is not the provider's fault. */
    @ExceptionHandler(PaymentGatewayNotConfiguredException.class)
    public ProblemDetail handleGatewayNotConfigured(PaymentGatewayNotConfiguredException e) {
        log.error("Payment request refused: {}", e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Payments unavailable",
                "Payments are not enabled on this server.");
    }

    /** 502: BTCPay answered with an error, sent something unusable, or couldn't be reached. */
    @ExceptionHandler(PaymentGatewayException.class)
    public ProblemDetail handleGatewayError(PaymentGatewayException e) {
        log.warn("Payment gateway error: {}", e.getMessage());
        return problem(HttpStatus.BAD_GATEWAY, "Payment provider error",
                "The payment provider is unavailable right now. Please try again.");
    }

    /**
     * Anything unexpected = a bug on our side. Log the full stack trace for us, but never send it
     * to the client: stack traces reveal class names, library versions and sometimes data.
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception e) {
        log.error("Unhandled exception", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", "An unexpected error occurred");
    }

    /** @Valid failures: add an "errors" map so the client knows exactly which field is wrong. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {

        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }

        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Invalid request", "One or more fields are invalid");
        body.setProperty("errors", fieldErrors);
        return ResponseEntity.badRequest().body(body);
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
