package com.tomatolive.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payment_webhook_events")
public class PaymentWebhookEvent {

    public enum ProcessingStatus {
        PROCESSED,
        IGNORED,
        AMOUNT_MISMATCH
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, unique = true, length = 128)
    private String eventId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "payment_reference", length = 128)
    private String paymentReference;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "reported_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal reportedAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, length = 32)
    private ProcessingStatus processingStatus;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected PaymentWebhookEvent() {
    }

    public PaymentWebhookEvent(
            String eventId,
            Long orderId,
            String paymentReference,
            String eventType,
            BigDecimal reportedAmount,
            ProcessingStatus processingStatus,
            Instant receivedAt
    ) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.paymentReference = paymentReference;
        this.eventType = eventType;
        this.reportedAmount = reportedAmount;
        this.processingStatus = processingStatus;
        this.receivedAt = receivedAt;
    }

    public Long getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public ProcessingStatus getProcessingStatus() {
        return processingStatus;
    }
}
