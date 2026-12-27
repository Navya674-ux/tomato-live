package com.tomatolive.order.domain;

import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.user.domain.Role;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces the Tomato Live order lifecycle:
 * PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED
 * Cancellation rules:
 * - CUSTOMER: may cancel own order while PLACED or ACCEPTED.
 * - RESTAURANT: may cancel own restaurant's order while PLACED, ACCEPTED, or READY (before pickup).
 * - ADMIN: may cancel while PLACED, ACCEPTED, or READY (before pickup).
 * - PICKED_UP, DELIVERED, and CANCELLED cannot be cancelled.
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        ALLOWED_TRANSITIONS.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    private OrderStateMachine() {
    }

    public static boolean canTransition(OrderStatus from, OrderStatus to) {
        Set<OrderStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(from, EnumSet.noneOf(OrderStatus.class));
        return allowed.contains(to);
    }

    public static boolean isCancellableBy(OrderStatus current, Role role) {
        if (!canTransition(current, OrderStatus.CANCELLED)) {
            return false;
        }
        return switch (role) {
            case CUSTOMER -> current == OrderStatus.PLACED || current == OrderStatus.ACCEPTED;
            case RESTAURANT, ADMIN -> current == OrderStatus.PLACED
                    || current == OrderStatus.ACCEPTED
                    || current == OrderStatus.READY;
            case RIDER -> false;
        };
    }

    public static void validateTransition(OrderStatus from, OrderStatus to, Role actorRole) {
        if (from == to) {
            throw new ConflictException("Order is already in status " + to);
        }
        if (!canTransition(from, to)) {
            throw new ConflictException("Invalid order status transition from " + from + " to " + to);
        }

        boolean roleAllowed = switch (to) {
            case ACCEPTED, READY -> actorRole == Role.RESTAURANT || actorRole == Role.ADMIN;
            case PICKED_UP, DELIVERED -> actorRole == Role.RIDER || actorRole == Role.ADMIN;
            case CANCELLED -> isCancellableBy(from, actorRole);
            case PLACED -> false;
        };

        if (!roleAllowed) {
            throw new ForbiddenException(
                    "Role " + actorRole + " is not allowed to transition order from " + from + " to " + to
            );
        }
    }
}
