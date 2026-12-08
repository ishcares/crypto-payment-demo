package com.ishita.payment.controller;

import com.ishita.payment.config.BtcPayWebhookProperties;
import com.ishita.payment.exception.InvalidWebhookSignatureException;
import com.ishita.payment.exception.MalformedWebhookException;
import com.ishita.payment.exception.WebhookTooLargeException;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.service.PaymentWebhookService;
import com.ishita.payment.service.WebhookResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/**
 * Where BTCPay sends its webhooks.
 *
 * Our answer tells BTCPay whether to send the event again:
 *   2xx = "got it, stop"; anything else = "try again later" (after 10 s, 1 min, then every
 *   10 minutes for about an hour). So we answer an error only when trying again can help:
 *
 *   200  handled, already handled, an event we ignore, or an invoice we don't know
 *   400  correctly signed but unreadable (a bug: BTCPay keeps it as a failed delivery that a
 *        person can resend after the fix)
 *   401  missing or wrong signature, with no details: telling an attacker why only helps them
 *   413  body too big to be a real webhook
 *   503  our database or BTCPay briefly unavailable: BTCPay will try again
 */
@RestController
@RequestMapping("/api/webhooks/payments")
@Tag(name = "Webhooks", description = "Payment notifications sent by BTCPay Server")
public class WebhookController {

    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

    static final String SIGNATURE_HEADER = "BTCPay-Sig";

    private final PaymentWebhookService webhookService;
    private final BtcPayWebhookProperties properties;

    public WebhookController(PaymentWebhookService webhookService, BtcPayWebhookProperties properties) {
        this.webhookService = webhookService;
        this.properties = properties;
    }

    @PostMapping
    @Operation(summary = "Receive a BTCPay webhook",
            description = "Called by BTCPay Server, not by customers. Requires a valid BTCPay-Sig signature.")
    @ApiResponse(responseCode = "200", description = "Handled (or nothing to do)")
    @ApiResponse(responseCode = "400", description = "Signed, but the message can't be read")
    @ApiResponse(responseCode = "401", description = "Missing or invalid signature")
    @ApiResponse(responseCode = "413", description = "Body too large")
    @ApiResponse(responseCode = "503", description = "Temporarily unable to process; BTCPay will retry")
    public ResponseEntity<Map<String, String>> receive(
            HttpServletRequest request,
            @RequestHeader(name = SIGNATURE_HEADER, required = false) String signature) throws IOException {

        byte[] body = readLimited(request);
        WebhookResult result = webhookService.handle(body, signature);
        return ResponseEntity.ok(Map.of("result", result.name()));
    }

    /**
     * Read the exact bytes BTCPay sent (the signature covers these bytes), but never more than
     * the limit: we stop reading at limit + 1 bytes instead of loading a huge body into memory.
     */
    private byte[] readLimited(HttpServletRequest request) throws IOException {
        long limit = properties.maxBodySize().toBytes();
        if (request.getContentLengthLong() > limit) {
            throw new WebhookTooLargeException(limit);
        }
        try (InputStream in = request.getInputStream()) {
            byte[] body = in.readNBytes((int) limit + 1);
            if (body.length > limit) {
                throw new WebhookTooLargeException(limit);
            }
            return body;
        }
    }

    // ---- Error answers for this endpoint only (they take priority over the global handler) ---

    @ExceptionHandler(InvalidWebhookSignatureException.class)
    public ProblemDetail invalidSignature() {
        // Deliberately no detail: not "missing header", not "wrong secret", just no.
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED);
        problem.setTitle("Unauthorized");
        return problem;
    }

    @ExceptionHandler(WebhookTooLargeException.class)
    public ProblemDetail tooLarge() {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONTENT_TOO_LARGE);
        problem.setTitle("Payload too large");
        return problem;
    }

    @ExceptionHandler(MalformedWebhookException.class)
    public ProblemDetail malformed(MalformedWebhookException e) {
        log.error("Could not read a correctly signed webhook: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setTitle("Unreadable webhook");
        return problem;
    }

    /**
     * Two copies of the same event arrived at the same moment; the database's unique rule let only
     * one through. The other one's work was rolled back, which is exactly right: answer 200.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> duplicate(DataIntegrityViolationException e) {
        log.info("Webhook event was handled by a simultaneous copy; nothing more to do");
        return ResponseEntity.ok(Map.of("result", WebhookResult.DUPLICATE.name()));
    }

    /** BTCPay unreachable or not configured, or our database is down: ask BTCPay to retry. */
    @ExceptionHandler({PaymentGatewayException.class, DataAccessException.class, TransactionException.class})
    public ProblemDetail retryLater(Exception e) {
        log.warn("Webhook could not be processed now, BTCPay will retry: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.SERVICE_UNAVAILABLE);
        problem.setTitle("Temporarily unavailable");
        return problem;
    }
}
