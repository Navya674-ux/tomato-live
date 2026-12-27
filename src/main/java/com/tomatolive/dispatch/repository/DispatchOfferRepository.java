package com.tomatolive.dispatch.repository;

import com.tomatolive.dispatch.domain.DispatchOffer;
import com.tomatolive.dispatch.domain.DispatchOfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o WHERE o.id = :id")
    Optional<DispatchOffer> findByIdForUpdate(@Param("id") Long id);

    List<DispatchOffer> findByRiderIdOrderByCreatedAtDesc(Long riderId);

    List<DispatchOffer> findByRiderIdAndStatusOrderByCreatedAtDesc(Long riderId, DispatchOfferStatus status);

    List<DispatchOffer> findByOrderId(Long orderId);

    List<DispatchOffer> findByOrderIdAndStatus(Long orderId, DispatchOfferStatus status);

    @Query("SELECT o.riderId FROM DispatchOffer o WHERE o.orderId = :orderId")
    List<Long> findOfferedRiderIdsByOrderId(@Param("orderId") Long orderId);

    @Query("SELECT o FROM DispatchOffer o WHERE o.status = :status AND o.expiresAt <= :now ORDER BY o.expiresAt ASC")
    List<DispatchOffer> findExpiredPendingOffers(@Param("status") DispatchOfferStatus status, @Param("now") Instant now);

    boolean existsByOrderIdAndStatus(Long orderId, DispatchOfferStatus status);

    @Query("SELECT COUNT(o) FROM DispatchOffer o WHERE o.riderId = :riderId AND o.status = :status AND o.expiresAt > :now")
    long countActivePendingOffersForRider(
            @Param("riderId") Long riderId,
            @Param("status") DispatchOfferStatus status,
            @Param("now") Instant now
    );
}
