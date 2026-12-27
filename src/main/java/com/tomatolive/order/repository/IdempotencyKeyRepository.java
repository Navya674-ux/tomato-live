package com.tomatolive.order.repository;

import com.tomatolive.order.domain.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, Long> {
    Optional<IdempotencyKey> findByCustomerIdAndKey(Long customerId, String key);
}
