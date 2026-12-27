package com.tomatolive.order.service;

import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.order.domain.Order;
import com.tomatolive.security.UserPrincipal;
import com.tomatolive.user.domain.Role;
import org.springframework.stereotype.Service;

@Service
public class OrderAuthorizationService {

    public void assertCanViewOrder(Order order, UserPrincipal principal) {
        if (hasOrderAccess(order, principal.userId(), principal.role())) {
            return;
        }
        throw new ForbiddenException("You do not have permission to access order " + order.getId());
    }

    public boolean hasOrderAccess(Order order, Long userId, Role role) {
        return switch (role) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomer().getId().equals(userId);
            case RESTAURANT -> order.getRestaurant().getOwner().getId().equals(userId);
            case RIDER -> order.getAssignedRider() != null
                    && order.getAssignedRider().getUser().getId().equals(userId);
        };
    }

    public boolean isOrderOwnerForTransition(Order order, UserPrincipal principal) {
        return switch (principal.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomer().getId().equals(principal.userId());
            case RESTAURANT -> order.getRestaurant().getOwner().getId().equals(principal.userId());
            case RIDER -> order.getAssignedRider() != null
                    && order.getAssignedRider().getUser().getId().equals(principal.userId());
        };
    }
}
