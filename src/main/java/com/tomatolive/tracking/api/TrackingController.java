package com.tomatolive.tracking.api;

import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.service.OrderAuthorizationService;
import com.tomatolive.security.CustomUserDetailsService;
import com.tomatolive.security.UserPrincipal;
import com.tomatolive.tracking.event.TrackingEvent;
import com.tomatolive.tracking.service.SseEmitterRegistry;
import com.tomatolive.tracking.service.TrackingTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Live Tracking (SSE)", description = "Real-time Server-Sent Events order tracking via Redis Pub/Sub")
public class TrackingController {

    private final OrderRepository orderRepository;
    private final OrderAuthorizationService authorizationService;
    private final SseEmitterRegistry emitterRegistry;
    private final TrackingTicketService ticketService;
    private final CustomUserDetailsService userDetailsService;
    private final RiderGeoIndex riderGeoIndex;
    private final Clock clock;

    public TrackingController(
            OrderRepository orderRepository,
            OrderAuthorizationService authorizationService,
            SseEmitterRegistry emitterRegistry,
            TrackingTicketService ticketService,
            CustomUserDetailsService userDetailsService,
            RiderGeoIndex riderGeoIndex,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.authorizationService = authorizationService;
        this.emitterRegistry = emitterRegistry;
        this.ticketService = ticketService;
        this.userDetailsService = userDetailsService;
        this.riderGeoIndex = riderGeoIndex;
        this.clock = clock;
    }

    @PostMapping("/{id}/track-ticket")
    @Operation(summary = "Issue a short-lived, single-use SSE ticket for browser EventSource compatibility")
    public ResponseEntity<TrackingTicketService.IssuedTicket> issueTrackTicket(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
        authorizationService.assertCanViewOrder(order, principal);
        return ResponseEntity.ok(ticketService.issueTicket(id, principal.userId()));
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Subscribe to real-time SSE updates (prefers Authorization Bearer header; supports single-use ?ticket=...)")
    public SseEmitter trackOrder(
            @PathVariable Long id,
            @RequestParam(required = false) String ticket,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UserPrincipal resolvedPrincipal = resolvePrincipal(id, ticket, principal);
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
        authorizationService.assertCanViewOrder(order, resolvedPrincipal);

        SseEmitter emitter = emitterRegistry.register(id);
        TrackingEvent snapshot = buildSnapshot(order);
        emitterRegistry.sendToEmitter(id, emitter, "snapshot", snapshot);
        return emitter;
    }

    private UserPrincipal resolvePrincipal(Long orderId, String ticket, UserPrincipal headerPrincipal) {
        if (headerPrincipal != null) {
            return headerPrincipal;
        }
        if (ticket != null && !ticket.isBlank()) {
            Long userId = ticketService.consumeTicket(ticket, orderId);
            return userDetailsService.loadByUserId(userId);
        }
        throw new UnauthorizedException("Authorization Bearer token or valid single-use tracking ticket is required");
    }

    private TrackingEvent buildSnapshot(Order order) {
        Long riderId = order.getAssignedRider() != null ? order.getAssignedRider().getId() : null;
        Double lat = null;
        Double lng = null;

        if (riderId != null) {
            Optional<RiderGeoIndex.LiveLocation> live = riderGeoIndex.getLiveLocation(riderId);
            if (live.isPresent()) {
                lat = live.get().latitude();
                lng = live.get().longitude();
            } else if (order.getAssignedRider().getLastLatitude() != null
                    && order.getAssignedRider().getLastLongitude() != null) {
                lat = order.getAssignedRider().getLastLatitude().doubleValue();
                lng = order.getAssignedRider().getLastLongitude().doubleValue();
            }
        }

        return new TrackingEvent(
                "snapshot",
                order.getId(),
                order.getStatus(),
                riderId,
                lat,
                lng,
                "Current order tracking snapshot",
                Instant.now(clock)
        );
    }
}
