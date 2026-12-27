package com.tomatolive.rider.domain;

import com.tomatolive.common.persistence.AuditableEntity;
import com.tomatolive.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

@Entity
@Table(name = "riders")
public class Rider extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(name = "vehicle_type", nullable = false, length = 32)
    private String vehicleType;

    @Enumerated(EnumType.STRING)
    @Column(name = "availability_status", nullable = false, length = 32)
    private AvailabilityStatus availabilityStatus = AvailabilityStatus.OFFLINE;

    @Column(name = "max_capacity", nullable = false)
    private int maxCapacity;

    @Column(name = "active_order_count", nullable = false)
    private int activeOrderCount = 0;

    @Column(name = "last_latitude", precision = 10, scale = 7)
    private BigDecimal lastLatitude;

    @Column(name = "last_longitude", precision = 10, scale = 7)
    private BigDecimal lastLongitude;

    @Column(name = "last_location_at")
    private Instant lastLocationAt;

    protected Rider() {
    }

    public Rider(User user, String vehicleType, int maxCapacity) {
        this.user = user;
        this.vehicleType = (vehicleType == null || vehicleType.isBlank()) ? "BIKE" : vehicleType.trim().toUpperCase();
        this.maxCapacity = Math.max(1, maxCapacity);
        this.availabilityStatus = AvailabilityStatus.OFFLINE;
        this.activeOrderCount = 0;
    }

    public void updateLocation(BigDecimal latitude, BigDecimal longitude, Instant timestamp) {
        this.lastLatitude = latitude;
        this.lastLongitude = longitude;
        this.lastLocationAt = timestamp;
        this.availabilityStatus = AvailabilityStatus.ONLINE;
    }

    public void markOffline() {
        this.availabilityStatus = AvailabilityStatus.OFFLINE;
    }

    public boolean isOnlineAt(Instant now, long offlineAfterSeconds) {
        if (availabilityStatus != AvailabilityStatus.ONLINE || lastLocationAt == null) {
            return false;
        }
        return Duration.between(lastLocationAt, now).compareTo(Duration.ofSeconds(offlineAfterSeconds)) <= 0;
    }

    public boolean hasRemainingCapacity() {
        return activeOrderCount < maxCapacity;
    }

    public void incrementActiveOrders() {
        if (activeOrderCount >= maxCapacity) {
            throw new IllegalStateException("Rider carrying capacity exceeded");
        }
        this.activeOrderCount++;
    }

    public void decrementActiveOrders() {
        if (this.activeOrderCount > 0) {
            this.activeOrderCount--;
        }
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getVehicleType() {
        return vehicleType;
    }

    public AvailabilityStatus getAvailabilityStatus() {
        return availabilityStatus;
    }

    public int getMaxCapacity() {
        return maxCapacity;
    }

    public int getActiveOrderCount() {
        return activeOrderCount;
    }

    public BigDecimal getLastLatitude() {
        return lastLatitude;
    }

    public BigDecimal getLastLongitude() {
        return lastLongitude;
    }

    public Instant getLastLocationAt() {
        return lastLocationAt;
    }
}
