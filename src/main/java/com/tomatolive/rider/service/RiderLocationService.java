package com.tomatolive.rider.service;

import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.dispatch.api.DispatchDtos.LocationUpdateRequest;
import com.tomatolive.dispatch.api.DispatchDtos.RiderLocationResponse;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.dispatch.service.DispatchService;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.rider.repository.RiderRepository;
import com.tomatolive.security.UserPrincipal;
import com.tomatolive.tracking.event.TrackingEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
public class RiderLocationService {

    private static final List<OrderStatus> ACTIVE_DELIVERY_STATUSES = List.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final RiderRepository riderRepository;
    private final OrderRepository orderRepository;
    private final RiderGeoIndex riderGeoIndex;
    private final DispatchService dispatchService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public RiderLocationService(
            RiderRepository riderRepository,
            OrderRepository orderRepository,
            RiderGeoIndex riderGeoIndex,
            DispatchService dispatchService,
            ApplicationEventPublisher eventPublisher,
            Clock clock
    ) {
        this.riderRepository = riderRepository;
        this.orderRepository = orderRepository;
        this.riderGeoIndex = riderGeoIndex;
        this.dispatchService = dispatchService;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional
    public RiderLocationResponse updateLocation(Long riderId, LocationUpdateRequest request, UserPrincipal principal) {
        dispatchService.assertRiderAccess(riderId, principal);

        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider not found: " + riderId));

        Instant now = Instant.now(clock);
        rider.updateLocation(request.latitude(), request.longitude(), now);

        boolean eligibleForOffers = rider.hasRemainingCapacity();
        riderGeoIndex.updateRiderLocation(
                rider.getId(),
                request.latitude().doubleValue(),
                request.longitude().doubleValue(),
                now,
                eligibleForOffers
        );

        // Publish live location updates for any active orders assigned to this rider
        List<Order> activeOrders = orderRepository.findByAssignedRiderIdAndStatusIn(rider.getId(), ACTIVE_DELIVERY_STATUSES);
        for (Order order : activeOrders) {
            eventPublisher.publishEvent(new TrackingEvent(
                    "location_update",
                    order.getId(),
                    order.getStatus(),
                    rider.getId(),
                    request.latitude().doubleValue(),
                    request.longitude().doubleValue(),
                    "Rider location updated",
                    now
            ));
        }

        return new RiderLocationResponse(
                rider.getId(),
                rider.getAvailabilityStatus(),
                rider.getLastLatitude(),
                rider.getLastLongitude(),
                rider.getActiveOrderCount(),
                rider.getMaxCapacity(),
                rider.getLastLocationAt()
        );
    }
}
