package com.tomatolive.dispatch.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Immutable assignment ledger enforcing UNIQUE(order_id) and UNIQUE(offer_id)
 * at the database engine level.
 */
@Entity
@Table(name = "order_assignments")
public class OrderAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, unique = true)
    private Long orderId;

    @Column(name = "rider_id", nullable = false)
    private Long riderId;

    @Column(name = "offer_id", nullable = false, unique = true)
    private Long offerId;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    protected OrderAssignment() {
    }

    public OrderAssignment(Long orderId, Long riderId, Long offerId, Instant assignedAt) {
        this.orderId = orderId;
        this.riderId = riderId;
        this.offerId = offerId;
        this.assignedAt = assignedAt;
    }

    public Long getId() {
        return id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public Long getRiderId() {
        return riderId;
    }

    public Long getOfferId() {
        return offerId;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }
}
