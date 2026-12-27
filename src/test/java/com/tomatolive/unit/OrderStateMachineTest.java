package com.tomatolive.unit;

import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.order.domain.OrderStateMachine;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.user.domain.Role;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    @Test
    void happyPathLifecycleSucceedsWithAuthorizedRoles() {
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, Role.RESTAURANT))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.ACCEPTED, OrderStatus.READY, Role.RESTAURANT))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.READY, OrderStatus.PICKED_UP, Role.RIDER))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, Role.RIDER))
                .doesNotThrowAnyException();
    }

    @Test
    void invalidTransitionsThrowConflict() {
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.READY, Role.RESTAURANT))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.DELIVERED, Role.ADMIN))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PICKED_UP, OrderStatus.CANCELLED, Role.ADMIN))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.DELIVERED, OrderStatus.CANCELLED, Role.ADMIN))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void unauthorizedRoleTransitionsThrowForbidden() {
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, Role.CUSTOMER))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.ACCEPTED, OrderStatus.READY, Role.RIDER))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.READY, OrderStatus.PICKED_UP, Role.RESTAURANT))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void cancellationRulesMatchPolicy() {
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.PLACED, Role.CUSTOMER)).isTrue();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.ACCEPTED, Role.CUSTOMER)).isTrue();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.READY, Role.CUSTOMER)).isFalse();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.READY, Role.RESTAURANT)).isTrue();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.READY, Role.ADMIN)).isTrue();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.PLACED, Role.RIDER)).isFalse();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.PICKED_UP, Role.ADMIN)).isFalse();
        assertThat(OrderStateMachine.isCancellableBy(OrderStatus.DELIVERED, Role.ADMIN)).isFalse();
    }
}
