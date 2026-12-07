package com.ishita.payment.controller;

import com.ishita.payment.dto.PaymentResponse;
import com.ishita.payment.service.PaymentService;
import com.ishita.payment.service.PaymentService.PaymentRequestResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders/{orderId}/payment")
@Tag(name = "Payments", description = "Get a crypto payment link for an order")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    /**
     * Safe to call repeatedly: calling again returns the same usable invoice instead
     * of creating another one. The status code tells the caller which happened.
     */
    @PostMapping
    @Operation(summary = "Get a payment link for an order",
            description = "Creates a BTCPay invoice, or returns the order's existing one if it is still usable.")
    @ApiResponse(responseCode = "201", description = "A new invoice was created")
    @ApiResponse(responseCode = "200", description = "The existing usable invoice was returned")
    @ApiResponse(responseCode = "404", description = "No order with that id")
    @ApiResponse(responseCode = "409", description = "Order is not PENDING (already paid, failed or expired)")
    @ApiResponse(responseCode = "502", description = "Payment provider returned an error or is unreachable")
    @ApiResponse(responseCode = "503", description = "Payments are not enabled on this server")
    @ApiResponse(responseCode = "504", description = "Payment provider took too long to respond")
    public ResponseEntity<PaymentResponse> requestPayment(@PathVariable UUID orderId) {
        PaymentRequestResult result = paymentService.requestPayment(orderId);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(PaymentResponse.from(orderId, result.invoice()));
    }
}
