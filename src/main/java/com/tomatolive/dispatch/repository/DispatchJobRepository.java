package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DispatchJobRepository extends JpaRepository<DispatchJob, Long> {

    Optional<DispatchJob> findByOrderId(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM DispatchJob j WHERE j.orderId = :orderId")
    Optional<DispatchJob> findByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Query("SELECT j FROM DispatchJob j WHERE j.status = :status AND j.nextAttemptAt <= :now ORDER BY j.nextAttemptAt ASC")
    List<DispatchJob> findDueJobs(@Param("status") DispatchJobStatus status, @Param("now") Instant now);
}
