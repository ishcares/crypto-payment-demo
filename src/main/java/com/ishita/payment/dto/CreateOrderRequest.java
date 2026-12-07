package com.ishita.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * JSON body of POST /api/orders.
 *
 * Two layers of validation, on purpose:
 *  - These annotations check the SHAPE of the request (present, not blank, positive) and give the
 *    client a per-field error list. They only run for HTTP requests (because of @Valid in the controller).
 *  - OrderService checks the BUSINESS rules (allowed currency, decimal places) and runs for every
 *    caller, HTTP or not.
 *
 * There is deliberately no "status" field: a client must never be able to set the payment status.
 */
public record CreateOrderRequest(

        @Schema(example = "Pro plan - 1 year")
        @NotBlank @Size(max = 255)
        String productName,

        @Schema(example = "49.99")
        @NotNull @Positive
        BigDecimal amount,

        @Schema(example = "USD", description = "ISO 4217 fiat code the order is priced in")
        @NotBlank @Size(min = 3, max = 3)
        String currency
) {
}
