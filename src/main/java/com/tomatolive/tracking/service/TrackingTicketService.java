package com.tomatolive.tracking.service;

import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.config.AppProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * Issues short-lived, single-use SSE tracking tickets stored in Redis.
 * Allows native browser EventSource connections without exposing long-lived JWTs in URLs.
 */
@Service
public class TrackingTicketService {

    private static final String KEY_PREFIX = "tomato:tracking:ticket:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redisTemplate;
    private final AppProperties appProperties;
    private final Clock clock;

    public TrackingTicketService(StringRedisTemplate redisTemplate, AppProperties appProperties, Clock clock) {
        this.redisTemplate = redisTemplate;
        this.appProperties = appProperties;
        this.clock = clock;
    }

    public record IssuedTicket(String ticket, Instant expiresAt, long ttlSeconds) {}

    public IssuedTicket issueTicket(Long orderId, Long userId) {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long ttlSeconds = appProperties.tracking().ticketTtlSeconds();
        String value = orderId + ":" + userId;

        redisTemplate.opsForValue().set(KEY_PREFIX + ticket, value, Duration.ofSeconds(ttlSeconds));
        return new IssuedTicket(ticket, Instant.now(clock).plusSeconds(ttlSeconds), ttlSeconds);
    }

    /**
     * Atomically consumes a single-use tracking ticket via Redis GETDEL.
     * Returns the userId authorized for the given orderId.
     */
    public Long consumeTicket(String ticket, Long expectedOrderId) {
        if (ticket == null || ticket.isBlank()) {
            throw new UnauthorizedException("Missing tracking ticket");
        }
        String raw = redisTemplate.opsForValue().getAndDelete(KEY_PREFIX + ticket);
        if (raw == null || raw.isBlank()) {
            throw new UnauthorizedException("Tracking ticket is invalid, expired, or already used");
        }
        String[] parts = raw.split(":");
        if (parts.length != 2) {
            throw new UnauthorizedException("Invalid tracking ticket payload");
        }
        Long ticketOrderId;
        Long userId;
        try {
            ticketOrderId = Long.parseLong(parts[0]);
            userId = Long.parseLong(parts[1]);
        } catch (NumberFormatException ex) {
            throw new UnauthorizedException("Invalid tracking ticket payload");
        }
        if (!ticketOrderId.equals(expectedOrderId)) {
            throw new UnauthorizedException("Tracking ticket is not valid for this order");
        }
        return userId;
    }
}
