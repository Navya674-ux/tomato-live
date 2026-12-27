package com.tomatolive.dispatch.domain;

import com.tomatolive.common.persistence.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "dispatch_offers")
public class DispatchOffer extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "dispatch_job_id", nullable = false)
    private Long dispatchJobId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "rider_id", nullable = false)
    private Long riderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DispatchOfferStatus status;

    @Column(name = "distance_meters", nullable = false)
    private double distanceMeters;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    /**
     * Populated strictly when status == ACCEPTED.
     * Unique database constraint guarantees no two riders can ever accept the same order.
     */
    @Column(name = "accepted_order_id", unique = true)
    private Long acceptedOrderId;

    protected DispatchOffer() {
    }

    public DispatchOffer(Long dispatchJobId, Long orderId, Long riderId, double distanceMeters, Instant expiresAt) {
        this.dispatchJobId = dispatchJobId;
        this.orderId = orderId;
        this.riderId = riderId;
        this.status = DispatchOfferStatus.PENDING;
        this.distanceMeters = distanceMeters;
        this.expiresAt = expiresAt;
    }

    public boolean isExpiredAt(Instant now) {
        return now.isAfter(expiresAt);
    }

    public void accept(Instant now) {
        this.status = DispatchOfferStatus.ACCEPTED;
        this.respondedAt = now;
        this.acceptedOrderId = this.orderId;
    }

    public void reject(Instant now) {
        this.status = DispatchOfferStatus.REJECTED;
        this.respondedAt = now;
    }

    public void expire(Instant now) {
        this.status = DispatchOfferStatus.EXPIRED;
        this.respondedAt = now;
    }

    public void cancel(Instant now) {
        this.status = DispatchOfferStatus.CANCELLED;
        this.respondedAt = now;
    }

    public Long getId() {
        return id;
    }

    public Long getDispatchJobId() {
        return dispatchJobId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public Long getRiderId() {
        return riderId;
    }

    public DispatchOfferStatus getStatus() {
        return status;
    }

    public double getDistanceMeters() {
        return distanceMeters;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }

    public Long getAcceptedOrderId() {
        return acceptedOrderId;
    }
}
