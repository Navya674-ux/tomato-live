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
@Table(name = "dispatch_jobs")
public class DispatchJob extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, unique = true)
    private Long orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DispatchJobStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    protected DispatchJob() {
    }

    public DispatchJob(Long orderId, Instant nextAttemptAt) {
        this.orderId = orderId;
        this.status = DispatchJobStatus.QUEUED;
        this.attemptCount = 0;
        this.nextAttemptAt = nextAttemptAt;
    }

    public void markOffering(Instant offerExpiresAt) {
        this.status = DispatchJobStatus.OFFERING;
        this.attemptCount++;
        this.nextAttemptAt = offerExpiresAt;
        this.lastError = null;
    }

    public void requeue(Instant nextAttemptAt, String reason) {
        this.status = DispatchJobStatus.QUEUED;
        this.nextAttemptAt = nextAttemptAt;
        this.lastError = reason;
    }

    public void markAssigned() {
        this.status = DispatchJobStatus.ASSIGNED;
        this.lastError = null;
    }

    public void markExhausted(String reason) {
        this.status = DispatchJobStatus.EXHAUSTED;
        this.lastError = reason;
    }

    public void markCancelled() {
        this.status = DispatchJobStatus.CANCELLED;
    }

    public Long getId() {
        return id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public DispatchJobStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }
}
