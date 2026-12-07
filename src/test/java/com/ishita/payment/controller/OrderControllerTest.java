package com.ishita.payment.controller;

import com.ishita.payment.entity.Order;
import com.ishita.payment.exception.OrderNotFoundException;
import com.ishita.payment.exception.OrderValidationException;
import com.ishita.payment.service.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.hamcrest.Matchers.endsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-layer slice test: only the controller + JSON + error handler are started.
 * No database, no real service (it's a Mockito mock), so these run fast and test the HTTP contract.
 */
@WebMvcTest(OrderController.class)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    /** An Order as if it came back from the database (JPA would normally set the id). */
    private static Order savedOrder(UUID id) {
        Order order = new Order("Pro plan", new BigDecimal("49.99"), "USD");
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    // ---- POST /api/orders -------------------------------------------------------------------

    @Test
    void createReturns201WithLocationAndBody() throws Exception {
        UUID id = UUID.randomUUID();
        when(orderService.createOrder("Pro plan", new BigDecimal("49.99"), "USD")).thenReturn(savedOrder(id));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 49.99, "currency": "USD"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/orders/" + id)))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.productName").value("Pro plan"))
                .andExpect(jsonPath("$.amount").value(49.99))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                // internal field must not leak into the API
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void clientCannotSetStatus() throws Exception {
        // A malicious client sends "status": "PAID". The DTO has no such field, so it's ignored
        // and the order is still created PENDING by the service.
        when(orderService.createOrder(anyString(), any(), anyString())).thenReturn(savedOrder(UUID.randomUUID()));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 49.99, "currency": "USD", "status": "PAID"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void missingFieldsReturn400WithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "", "amount": -5}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.errors.productName").exists())
                .andExpect(jsonPath("$.errors.amount").exists())
                .andExpect(jsonPath("$.errors.currency").exists());

        // @Valid rejected it before the service was ever called.
        verify(orderService, never()).createOrder(any(), any(), any());
    }

    @Test
    void businessRuleViolationReturns400() throws Exception {
        when(orderService.createOrder(anyString(), any(), anyString()))
                .thenThrow(new OrderValidationException("Currency not supported: EUR"));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 10, "currency": "EUR"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid order"))
                .andExpect(jsonPath("$.detail").value("Currency not supported: EUR"));
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ this is not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void unexpectedErrorReturns500WithoutLeakingDetails() throws Exception {
        when(orderService.createOrder(anyString(), any(), anyString()))
                .thenThrow(new IllegalStateException("db password is hunter2"));

        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 10, "currency": "USD"}
                                """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred"));
    }

    // ---- GET /api/orders/{id} ---------------------------------------------------------------

    @Test
    void getReturnsOrder() throws Exception {
        UUID id = UUID.randomUUID();
        when(orderService.getOrder(id)).thenReturn(savedOrder(id));

        mockMvc.perform(get("/api/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void getUnknownOrderReturns404() throws Exception {
        UUID id = UUID.randomUUID();
        when(orderService.getOrder(id)).thenThrow(new OrderNotFoundException(id));

        mockMvc.perform(get("/api/orders/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Order not found"));
    }

    @Test
    void getWithNonUuidIdReturns400() throws Exception {
        mockMvc.perform(get("/api/orders/not-a-uuid"))
                .andExpect(status().isBadRequest());
    }
}
