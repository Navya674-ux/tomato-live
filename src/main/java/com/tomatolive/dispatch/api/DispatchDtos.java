package com.tomatolive.dispatch.api;

import com.tomatolive.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.rider.domain.AvailabilityStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public final class DispatchDtos {

    private DispatchDtos() {
    }

    public record LocationUpdateRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude
    ) {
    }

    public record RiderLocationResponse(
            Long riderId,
            AvailabilityStatus availabilityStatus,
            BigDecimal latitude,
            BigDecimal longitude,
            int activeOrderCount,
            int maxCapacity,
            Instant lastLocationAt
    ) {
    }

    public record DispatchOfferResponse(
            Long id,
            Long orderId,
            Long riderId,
            DispatchOfferStatus status,
            double distanceMeters,
            Instant expiresAt,
            long remainingSeconds,
            BigDecimal pickupLat,
            BigDecimal pickupLng,
            BigDecimal deliveryLat,
            BigDecimal deliveryLng,
            BigDecimal orderTotal,
            Instant createdAt,
            Instant respondedAt
    ) {
    }

    public record OfferAcceptResponse(
            Long offerId,
            Long orderId,
            Long riderId,
            DispatchOfferStatus status,
            Instant assignedAt,
            int riderActiveOrderCount,
            int riderMaxCapacity
    ) {
    }
}
