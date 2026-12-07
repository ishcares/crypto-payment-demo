package com.ishita.payment.controller;

import com.ishita.payment.entity.Order;
import com.ishita.payment.entity.PaymentInvoice;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.exception.OrderNotFoundException;
import com.ishita.payment.exception.OrderNotPayableException;
import com.ishita.payment.gateway.GatewayInvoice;
import com.ishita.payment.gateway.GatewayInvoiceStatus;
import com.ishita.payment.gateway.PaymentGatewayException;
import com.ishita.payment.gateway.PaymentGatewayNotConfiguredException;
import com.ishita.payment.gateway.PaymentGatewayTimeoutException;
import com.ishita.payment.service.PaymentService;
import com.ishita.payment.service.PaymentService.PaymentRequestResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP contract of POST /api/orders/{id}/payment: status codes and JSON, with the service mocked. */
@WebMvcTest(PaymentController.class)
class PaymentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PaymentService paymentService;

    private final UUID orderId = UUID.randomUUID();

    private PaymentInvoice invoice() {
        Order order = new Order("Pro plan", new BigDecimal("49.99"), "USD");
        return PaymentInvoice.create(order, "BTCPAY", new GatewayInvoice("INV-1", "https://btcpay.test/i/INV-1",
                GatewayInvoiceStatus.NEW, Instant.parse("2026-12-07T10:15:00Z")));
    }

    @Test
    void newInvoiceReturns201WithPaymentLink() throws Exception {
        when(paymentService.requestPayment(orderId)).thenReturn(new PaymentRequestResult(invoice(), true));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.provider").value("BTCPAY"))
                .andExpect(jsonPath("$.invoiceId").value("INV-1"))
                .andExpect(jsonPath("$.checkoutLink").value("https://btcpay.test/i/INV-1"))
                .andExpect(jsonPath("$.status").value("NEW"))
                .andExpect(jsonPath("$.amount").value(49.99))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-07T10:15:00Z"));
    }

    @Test
    void reusedInvoiceReturns200() throws Exception {
        when(paymentService.requestPayment(orderId)).thenReturn(new PaymentRequestResult(invoice(), false));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceId").value("INV-1"));
    }

    @Test
    void unknownOrderReturns404() throws Exception {
        when(paymentService.requestPayment(orderId)).thenThrow(new OrderNotFoundException(orderId));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isNotFound());
    }

    @Test
    void paidOrderReturns409() throws Exception {
        when(paymentService.requestPayment(orderId))
                .thenThrow(new OrderNotPayableException(orderId, OrderStatus.PAID));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be paid"));
    }

    @Test
    void btcPayErrorReturns502WithoutInternalDetails() throws Exception {
        when(paymentService.requestPayment(orderId))
                .thenThrow(new PaymentGatewayException("BTCPay create invoice failed with HTTP 403"));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("Payment provider error"))
                .andExpect(content().string(not(containsString("403")))); // internal detail stays in our logs
    }

    @Test
    void slowBtcPayReturns504() throws Exception {
        when(paymentService.requestPayment(orderId))
                .thenThrow(new PaymentGatewayTimeoutException("BTCPay create invoice timed out", null));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.title").value("Payment provider timeout"));
    }

    @Test
    void missingBtcPayConfigurationReturns503() throws Exception {
        when(paymentService.requestPayment(orderId))
                .thenThrow(new PaymentGatewayNotConfiguredException("BTCPay is not configured"));

        mockMvc.perform(post("/api/orders/{id}/payment", orderId))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Payments are not enabled on this server."));
    }

    @Test
    void nonUuidOrderIdReturns400() throws Exception {
        mockMvc.perform(post("/api/orders/not-a-uuid/payment"))
                .andExpect(status().isBadRequest());
    }
}
