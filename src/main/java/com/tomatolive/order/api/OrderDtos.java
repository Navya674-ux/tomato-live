package com.tomatolive.order.api;

import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.user.domain.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record OrderItemRequest(
            @NotNull Long menuItemId,
            @Min(1) @Max(50) int quantity
    ) {
    }

    public record CreateOrderRequest(
            @NotNull Long restaurantId,
            @NotEmpty @Valid List<OrderItemRequest> items,
            @NotBlank @Size(max = 500) String deliveryAddress,
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal deliveryLat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal deliveryLng,
            @Size(max = 500) String notes
    ) {
    }

    public record UpdateOrderStatusRequest(
            @NotNull OrderStatus status,
            @Size(max = 500) String reason
    ) {
    }

    public record OrderItemResponse(
            Long menuItemId,
            String itemName,
            BigDecimal unitPrice,
            int quantity,
            BigDecimal lineTotal
    ) {
    }

    public record OrderStatusHistoryResponse(
            OrderStatus fromStatus,
            OrderStatus toStatus,
            Long changedByUserId,
            Role changedByRole,
            String reason,
            Instant changedAt
    ) {
    }

    /**
     * Mandatory contract: every order JSON response includes id, status, and total.
     */
    public record OrderResponse(
            Long id,
            OrderStatus status,
            BigDecimal total,
            PaymentStatus paymentStatus,
            Long customerId,
            Long restaurantId,
            Long assignedRiderId,
            BigDecimal subtotal,
            BigDecimal deliveryFee,
            BigDecimal tax,
            String deliveryAddress,
            BigDecimal deliveryLat,
            BigDecimal deliveryLng,
            String notes,
            String cancellationReason,
            List<OrderItemResponse> items,
            List<OrderStatusHistoryResponse> statusHistory,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
