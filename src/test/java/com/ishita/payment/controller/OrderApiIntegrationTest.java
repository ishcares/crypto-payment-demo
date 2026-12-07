package com.ishita.payment.controller;

import com.ishita.payment.AbstractIntegrationTest;
import com.ishita.payment.entity.Order;
import com.ishita.payment.enums.OrderStatus;
import com.ishita.payment.repository.OrderRepository;
import com.ishita.payment.repository.PaymentInvoiceRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End to end through every layer: HTTP -> controller -> service -> JPA -> real PostgreSQL.
 * Unlike OrderControllerTest, nothing is mocked here.
 */
@AutoConfigureMockMvc
class OrderApiIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentInvoiceRepository invoiceRepository;

    @BeforeEach
    void cleanDatabase() {
        // Invoices first: the foreign key forbids deleting orders that still have invoices.
        invoiceRepository.deleteAll();
        orderRepository.deleteAll();
    }

    @Test
    void createdOrderIsStoredAndCanBeFetched() throws Exception {
        String body = mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "  Pro plan  ", "amount": 49.99, "currency": "usd"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));

        // Check what actually landed in the database, not just what the API echoed back.
        Order stored = orderRepository.findById(id).orElseThrow();
        assertEquals("Pro plan", stored.getProductName());
        assertEquals(0, new BigDecimal("49.99").compareTo(stored.getAmount()));
        assertEquals("USD", stored.getCurrency());
        assertEquals(OrderStatus.PENDING, stored.getStatus());
        assertNotNull(stored.getCreatedAt());

        mockMvc.perform(get("/api/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productName").value("Pro plan"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void invalidOrderIsNotStored() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productName": "Pro plan", "amount": 10.999, "currency": "USD"}
                                """))
                .andExpect(status().isBadRequest());

        assertEquals(0, orderRepository.count());
    }

    @Test
    void unknownOrderReturns404() throws Exception {
        mockMvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void swaggerSpecIsPublished() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/orders']").exists());
    }
}
