package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.OrderAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OrderAssignmentRepository extends JpaRepository<OrderAssignment, Long> {
    Optional<OrderAssignment> findByOrderId(Long orderId);
    boolean existsByOrderId(Long orderId);
}
