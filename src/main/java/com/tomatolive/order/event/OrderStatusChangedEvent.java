package com.tomatolive.order.event;

import com.tomatolive.order.domain.OrderStatus;

import java.time.Instant;

public record OrderStatusChangedEvent(
        Long orderId,
        OrderStatus fromStatus,
        OrderStatus toStatus,
        Long assignedRiderId,
        String message,
        Instant occurredAt
) {
}
