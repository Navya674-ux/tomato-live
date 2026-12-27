package com.tomatolive.order.service;

import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.order.api.OrderDtos.CreateOrderRequest;
import com.tomatolive.order.api.OrderDtos.OrderItemRequest;
import com.tomatolive.order.api.OrderDtos.OrderItemResponse;
import com.tomatolive.order.api.OrderDtos.OrderResponse;
import com.tomatolive.order.api.OrderDtos.OrderStatusHistoryResponse;
import com.tomatolive.order.api.OrderDtos.UpdateOrderStatusRequest;
import com.tomatolive.order.domain.IdempotencyKey;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderItem;
import com.tomatolive.order.domain.OrderStateMachine;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.domain.OrderStatusHistory;
import com.tomatolive.order.event.OrderCancelledEvent;
import com.tomatolive.order.event.OrderReadyForDispatchEvent;
import com.tomatolive.order.event.OrderStatusChangedEvent;
import com.tomatolive.order.repository.IdempotencyKeyRepository;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.repository.OrderStatusHistoryRepository;
import com.tomatolive.restaurant.domain.MenuItem;
import com.tomatolive.restaurant.domain.Restaurant;
import com.tomatolive.restaurant.repository.MenuItemRepository;
import com.tomatolive.restaurant.repository.RestaurantRepository;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.rider.repository.RiderRepository;
import com.tomatolive.security.UserPrincipal;
import com.tomatolive.user.domain.Role;
import com.tomatolive.user.domain.User;
import com.tomatolive.user.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RiderGeoIndex riderGeoIndex;
    private final OrderAuthorizationService authorizationService;
    private final ApplicationEventPublisher eventPublisher;
    private final AppProperties appProperties;
    private final Clock clock;

    public OrderService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            UserRepository userRepository,
            RiderRepository riderRepository,
            RiderGeoIndex riderGeoIndex,
            OrderAuthorizationService authorizationService,
            ApplicationEventPublisher eventPublisher,
            AppProperties appProperties,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.riderGeoIndex = riderGeoIndex;
        this.authorizationService = authorizationService;
        this.eventPublisher = eventPublisher;
        this.appProperties = appProperties;
        this.clock = clock;
    }

    public record CreateOrderResult(OrderResponse response, int httpStatus, boolean replayed) {}

    @Transactional
    public CreateOrderResult createOrder(CreateOrderRequest request, String idempotencyKeyHeader, UserPrincipal principal) {
        if (principal.role() != Role.CUSTOMER && principal.role() != Role.ADMIN) {
            throw new ForbiddenException("Only CUSTOMER or ADMIN accounts can place orders");
        }
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyHeader);
        String requestHash = hashRequest(request);

        Optional<IdempotencyKey> existing = idempotencyKeyRepository.findByCustomerIdAndKey(principal.userId(), idempotencyKey);
        if (existing.isPresent()) {
            return resolveExistingIdempotency(existing.get(), requestHash);
        }

        User customer = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found"));
        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found: " + request.restaurantId()));
        if (!restaurant.isOpen()) {
            throw new ConflictException("Restaurant is currently closed for orders");
        }

        // Merge duplicate menu item IDs cleanly while preserving deterministic order
        Map<Long, Integer> mergedQuantities = new LinkedHashMap<>();
        for (OrderItemRequest itemReq : request.items()) {
            mergedQuantities.merge(itemReq.menuItemId(), itemReq.quantity(), Integer::sum);
        }

        List<MenuItem> menuItems = menuItemRepository.findAllById(mergedQuantities.keySet());
        Map<Long, MenuItem> menuById = menuItems.stream()
                .collect(Collectors.toMap(MenuItem::getId, mi -> mi));

        BigDecimal subtotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (Map.Entry<Long, Integer> entry : mergedQuantities.entrySet()) {
            MenuItem mi = menuById.get(entry.getKey());
            if (mi == null) {
                throw new ResourceNotFoundException("Menu item not found: " + entry.getKey());
            }
            if (!mi.getRestaurant().getId().equals(restaurant.getId())) {
                throw new BadRequestException("Menu item " + mi.getId() + " does not belong to restaurant " + restaurant.getId());
            }
            if (!mi.isAvailable()) {
                throw new ConflictException("Menu item is currently unavailable: " + mi.getName());
            }
            BigDecimal lineTotal = mi.getPrice().multiply(BigDecimal.valueOf(entry.getValue())).setScale(2, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal);
        }

        BigDecimal deliveryFee = appProperties.pricing().deliveryFee().setScale(2, RoundingMode.HALF_UP);
        BigDecimal tax = subtotal.multiply(appProperties.pricing().taxRate()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = subtotal.add(deliveryFee).add(tax).setScale(2, RoundingMode.HALF_UP);

        Order order = new Order(
                customer,
                restaurant,
                subtotal,
                deliveryFee,
                tax,
                total,
                request.deliveryAddress(),
                request.deliveryLat(),
                request.deliveryLng(),
                request.notes()
        );
        for (Map.Entry<Long, Integer> entry : mergedQuantities.entrySet()) {
            order.addItem(new OrderItem(menuById.get(entry.getKey()), entry.getValue()));
        }

        Order savedOrder = orderRepository.save(order);
        Instant now = Instant.now(clock);
        historyRepository.save(new OrderStatusHistory(
                savedOrder, null, OrderStatus.PLACED, principal.userId(), principal.role(), "Order placed", now
        ));

        try {
            idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                    idempotencyKey,
                    principal.userId(),
                    requestHash,
                    savedOrder.getId(),
                    HttpStatus.CREATED.value(),
                    now
            ));
        } catch (DataIntegrityViolationException ex) {
            IdempotencyKey raceWinner = idempotencyKeyRepository.findByCustomerIdAndKey(principal.userId(), idempotencyKey)
                    .orElseThrow(() -> ex);
            return resolveExistingIdempotency(raceWinner, requestHash);
        }

        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                savedOrder.getId(), null, OrderStatus.PLACED, null, "Order placed", now
        ));

        return new CreateOrderResult(toResponse(savedOrder), HttpStatus.CREATED.value(), false);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(Long orderId, UserPrincipal principal) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        authorizationService.assertCanViewOrder(order, principal);
        return toResponse(order);
    }

    @Transactional
    public OrderResponse updateStatus(Long orderId, UpdateOrderStatusRequest request, UserPrincipal principal) {
        // Lock order row to serialize concurrent status updates and dispatch acceptance
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        if (!authorizationService.isOrderOwnerForTransition(order, principal)) {
            throw new ForbiddenException("You do not have permission to update order " + orderId);
        }

        OrderStatus from = order.getStatus();
        OrderStatus to = request.status();
        OrderStateMachine.validateTransition(from, to, principal.role());

        // Require an assigned rider before picking up / delivering
        if ((to == OrderStatus.PICKED_UP || to == OrderStatus.DELIVERED) && order.getAssignedRider() == null) {
            throw new ConflictException("Order cannot transition to " + to + " without an assigned rider");
        }

        order.transitionTo(to, request.reason());
        Instant now = Instant.now(clock);

        // Release rider capacity on DELIVERED or CANCELLED
        if ((to == OrderStatus.DELIVERED || to == OrderStatus.CANCELLED) && order.getAssignedRider() != null) {
            Rider rider = riderRepository.findByIdForUpdate(order.getAssignedRider().getId()).orElse(null);
            if (rider != null) {
                rider.decrementActiveOrders();
                // Restore rider to Redis GEO if still online and under capacity
                if (rider.isOnlineAt(now, appProperties.dispatch().riderOfflineSeconds())
                        && rider.hasRemainingCapacity()
                        && rider.getLastLatitude() != null
                        && rider.getLastLongitude() != null) {
                    riderGeoIndex.updateRiderLocation(
                            rider.getId(),
                            rider.getLastLatitude().doubleValue(),
                            rider.getLastLongitude().doubleValue(),
                            rider.getLastLocationAt(),
                            true
                    );
                }
            }
        }

        historyRepository.save(new OrderStatusHistory(
                order, from, to, principal.userId(), principal.role(), request.reason(), now
        ));

        Long assignedRiderId = order.getAssignedRider() != null ? order.getAssignedRider().getId() : null;
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(), from, to, assignedRiderId,
                request.reason() != null && !request.reason().isBlank() ? request.reason() : "Order status updated to " + to,
                now
        ));

        if (to == OrderStatus.READY) {
            eventPublisher.publishEvent(new OrderReadyForDispatchEvent(order.getId()));
        } else if (to == OrderStatus.CANCELLED) {
            eventPublisher.publishEvent(new OrderCancelledEvent(order.getId()));
        }

        return toResponse(order);
    }

    public OrderResponse toResponse(Order order) {
        List<OrderItemResponse> itemResponses = order.getItems().stream()
                .map(i -> new OrderItemResponse(
                        i.getMenuItem().getId(),
                        i.getItemName(),
                        i.getUnitPrice(),
                        i.getQuantity(),
                        i.getLineTotal()
                ))
                .toList();

        List<OrderStatusHistoryResponse> historyResponses = historyRepository
                .findByOrderIdOrderByChangedAtAscIdAsc(order.getId()).stream()
                .map(h -> new OrderStatusHistoryResponse(
                        h.getFromStatus(),
                        h.getToStatus(),
                        h.getChangedByUserId(),
                        h.getChangedByRole(),
                        h.getReason(),
                        h.getChangedAt()
                ))
                .toList();

        return new OrderResponse(
                order.getId(),
                order.getStatus(),
                order.getTotal(),
                order.getPaymentStatus(),
                order.getCustomer().getId(),
                order.getRestaurant().getId(),
                order.getAssignedRider() != null ? order.getAssignedRider().getId() : null,
                order.getSubtotal(),
                order.getDeliveryFee(),
                order.getTax(),
                order.getDeliveryAddress(),
                order.getDeliveryLat(),
                order.getDeliveryLng(),
                order.getNotes(),
                order.getCancellationReason(),
                itemResponses,
                historyResponses,
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }

    private CreateOrderResult resolveExistingIdempotency(IdempotencyKey existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new ConflictException("Idempotency-Key was already used with a different request payload");
        }
        Order existingOrder = orderRepository.findById(existing.getOrderId())
                .orElseThrow(() -> new ResourceNotFoundException("Original order not found: " + existing.getOrderId()));
        return new CreateOrderResult(toResponse(existingOrder), existing.getResponseStatus(), true);
    }

    private String normalizeIdempotencyKey(String header) {
        if (header == null || header.isBlank()) {
            throw new BadRequestException("Idempotency-Key header is required");
        }
        String trimmed = header.trim();
        if (trimmed.length() > 128) {
            throw new BadRequestException("Idempotency-Key must not exceed 128 characters");
        }
        return trimmed;
    }

    private String hashRequest(CreateOrderRequest request) {
        String itemsCanonical = request.items().stream()
                .sorted(Comparator.comparing(OrderItemRequest::menuItemId))
                .map(i -> i.menuItemId() + ":" + i.quantity())
                .collect(Collectors.joining(","));

        String canonical = request.restaurantId()
                + "|" + itemsCanonical
                + "|" + request.deliveryAddress().trim()
                + "|" + request.deliveryLat().stripTrailingZeros().toPlainString()
                + "|" + request.deliveryLng().stripTrailingZeros().toPlainString()
                + "|" + (request.notes() == null ? "" : request.notes().trim());

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
