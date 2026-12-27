package com.tomatolive.rider.repository;

import com.tomatolive.rider.domain.AvailabilityStatus;
import com.tomatolive.rider.domain.Rider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RiderRepository extends JpaRepository<Rider, Long> {

    Optional<Rider> findByUserId(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT r FROM Rider r WHERE r.availabilityStatus = :status AND r.lastLocationAt < :cutoff")
    List<Rider> findStaleOnlineRiders(
            @Param("status") AvailabilityStatus status,
            @Param("cutoff") Instant cutoff
    );
}
