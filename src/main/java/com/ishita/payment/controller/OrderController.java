package com.ishita.payment.controller;

import com.ishita.payment.dto.CreateOrderRequest;
import com.ishita.payment.dto.OrderResponse;
import com.ishita.payment.entity.Order;
import com.ishita.payment.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

/**
 * HTTP layer only: turn JSON into method calls and results into JSON.
 * No business rules here; they live in OrderService so they apply to every caller.
 * Errors are not handled here either; they bubble up to GlobalExceptionHandler.
 */
@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Create and look up merchant orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    @Operation(summary = "Create an order", description = "New orders always start in status PENDING.")
    @ApiResponse(responseCode = "201", description = "Order created; Location header points to it")
    @ApiResponse(responseCode = "400", description = "Invalid request (see 'detail' and 'errors')")
    public ResponseEntity<OrderResponse> createOrder(@Valid @RequestBody CreateOrderRequest request) {
        Order order = orderService.createOrder(request.productName(), request.amount(), request.currency());

        // REST convention: 201 Created + a Location header with the new resource's URL.
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(order.getId())
                .toUri();
        return ResponseEntity.created(location).body(OrderResponse.from(order));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an order by id")
    @ApiResponse(responseCode = "200", description = "Order found")
    @ApiResponse(responseCode = "404", description = "No order with that id")
    public OrderResponse getOrder(@PathVariable UUID id) {
        return OrderResponse.from(orderService.getOrder(id));
    }
}
