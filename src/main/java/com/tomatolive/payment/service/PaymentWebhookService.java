package com.tomatolive.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.config.AppProperties;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.PaymentStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.payment.domain.PaymentWebhookEvent;
import com.tomatolive.payment.domain.PaymentWebhookEvent.ProcessingStatus;
import com.tomatolive.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.tracking.event.TrackingEvent;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class PaymentWebhookService {

    private final PaymentWebhookEventRepository eventRepository;
    private final OrderRepository orderRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final Clock clock;

    public PaymentWebhookService(
            PaymentWebhookEventRepository eventRepository,
            OrderRepository orderRepository,
            ApplicationEventPublisher eventPublisher,
            AppProperties appProperties,
            ObjectMapper objectMapper,
            Validator validator,
            Clock clock
    ) {
        this.eventRepository = eventRepository;
        this.orderRepository = orderRepository;
        this.eventPublisher = eventPublisher;
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.clock = clock;
    }

    public record PaymentWebhookPayload(
            @NotBlank String eventId,
            @NotNull Long orderId,
            @NotBlank String eventType,
            @NotNull @DecimalMin("0.00") BigDecimal amount,
            String paymentReference
    ) {
    }

    public record PaymentWebhookResponse(
            String eventId,
            Long orderId,
            PaymentStatus paymentStatus,
            boolean duplicate,
            String message
    ) {
    }

    @Transactional(noRollbackFor = ConflictException.class)
    public PaymentWebhookResponse processWebhook(String rawBody, String signatureHeader) {
        verifySignature(rawBody, signatureHeader);

        PaymentWebhookPayload payload = parseAndValidate(rawBody);
        Instant now = Instant.now(clock);

        Optional<PaymentWebhookEvent> existing = eventRepository.findByEventId(payload.eventId());
        if (existing.isPresent()) {
            Order order = orderRepository.findById(existing.get().getOrderId()).orElse(null);
            return new PaymentWebhookResponse(
                    payload.eventId(),
                    payload.orderId(),
                    order != null ? order.getPaymentStatus() : null,
                    true,
                    "Duplicate webhook event ignored"
            );
        }

        Order order = orderRepository.findByIdForUpdate(payload.orderId())
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + payload.orderId()));

        // Strictly verify payment amount against server-calculated order total
        if (order.getTotal().compareTo(payload.amount()) != 0) {
            eventRepository.save(new PaymentWebhookEvent(
                    payload.eventId(),
                    order.getId(),
                    payload.paymentReference(),
                    payload.eventType(),
                    payload.amount(),
                    ProcessingStatus.AMOUNT_MISMATCH,
                    now
            ));
            throw new ConflictException(
                    "Payment amount mismatch: expected " + order.getTotal() + " but received " + payload.amount()
            );
        }

        PaymentStatus newPaymentStatus = switch (payload.eventType().trim().toUpperCase()) {
            case "PAYMENT_SUCCEEDED", "CAPTURED", "PAID" -> PaymentStatus.PAID;
            case "PAYMENT_FAILED", "FAILED" -> PaymentStatus.FAILED;
            case "PAYMENT_REFUNDED", "REFUNDED" -> PaymentStatus.REFUNDED;
            default -> null;
        };

        if (newPaymentStatus == null) {
            eventRepository.save(new PaymentWebhookEvent(
                    payload.eventId(),
                    order.getId(),
                    payload.paymentReference(),
                    payload.eventType(),
                    payload.amount(),
                    ProcessingStatus.IGNORED,
                    now
            ));
            return new PaymentWebhookResponse(
                    payload.eventId(),
                    order.getId(),
                    order.getPaymentStatus(),
                    false,
                    "Unsupported event type ignored: " + payload.eventType()
            );
        }

        order.setPaymentStatus(newPaymentStatus);
        eventRepository.save(new PaymentWebhookEvent(
                payload.eventId(),
                order.getId(),
                payload.paymentReference(),
                payload.eventType(),
                payload.amount(),
                ProcessingStatus.PROCESSED,
                now
        ));

        eventPublisher.publishEvent(new TrackingEvent(
                "payment_update",
                order.getId(),
                order.getStatus(),
                order.getAssignedRider() != null ? order.getAssignedRider().getId() : null,
                null,
                null,
                "Payment status updated to " + newPaymentStatus,
                now
        ));

        return new PaymentWebhookResponse(
                payload.eventId(),
                order.getId(),
                newPaymentStatus,
                false,
                "Payment webhook processed successfully"
        );
    }

    public static String computeHmacSha256(String body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to compute HMAC-SHA256", ex);
        }
    }

    private void verifySignature(String rawBody, String signatureHeader) {
        if (!appProperties.payment().signatureRequired()) {
            return;
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new UnauthorizedException("Missing X-Webhook-Signature header");
        }
        String normalized = signatureHeader.trim();
        if (normalized.startsWith("sha256=")) {
            normalized = normalized.substring("sha256=".length());
        }
        String expected = computeHmacSha256(rawBody, appProperties.payment().webhookSecret());
        boolean match = MessageDigest.isEqual(
                expected.toLowerCase().getBytes(StandardCharsets.UTF_8),
                normalized.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
        if (!match) {
            throw new UnauthorizedException("Invalid webhook signature");
        }
    }

    private PaymentWebhookPayload parseAndValidate(String rawBody) {
        PaymentWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, PaymentWebhookPayload.class);
        } catch (IOException ex) {
            throw new BadRequestException("Malformed payment webhook JSON payload");
        }
        Set<ConstraintViolation<PaymentWebhookPayload>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .collect(Collectors.joining("; "));
            throw new BadRequestException(message);
        }
        return payload;
    }
}
