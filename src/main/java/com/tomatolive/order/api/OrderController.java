package com.tomatolive.order.api;

import com.tomatolive.order.api.OrderDtos.CreateOrderRequest;
import com.tomatolive.order.api.OrderDtos.OrderResponse;
import com.tomatolive.order.api.OrderDtos.UpdateOrderStatusRequest;
import com.tomatolive.order.service.OrderService;
import com.tomatolive.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Order creation, retrieval, and lifecycle transitions")
public class OrderController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    @Operation(summary = "Place a new order idempotently (requires Idempotency-Key header)")
    public ResponseEntity<OrderResponse> createOrder(
            @Parameter(description = "Unique idempotency key per logical order creation")
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        OrderService.CreateOrderResult result = orderService.createOrder(request, idempotencyKey, principal);
        return ResponseEntity.status(result.httpStatus())
                .header("X-Idempotency-Replayed", String.valueOf(result.replayed()))
                .body(result.response());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get order details (includes id, status, and total)")
    public ResponseEntity<OrderResponse> getOrder(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(orderService.getOrder(id, principal));
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Transition order status (PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED or CANCELLED)")
    public ResponseEntity<OrderResponse> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody UpdateOrderStatusRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(orderService.updateStatus(id, request, principal));
    }
}
