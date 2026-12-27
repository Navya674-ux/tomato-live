package com.tomatolive.tracking.event;

import com.tomatolive.order.domain.OrderStatus;

import java.time.Instant;

public record TrackingEvent(
        String eventType,
        Long orderId,
        OrderStatus status,
        Long riderId,
        Double latitude,
        Double longitude,
        String message,
        Instant timestamp
) {
}
