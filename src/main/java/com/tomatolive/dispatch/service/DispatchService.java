package com.tomatolive.dispatch.service;

import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.api.DispatchDtos.DispatchOfferResponse;
import com.tomatolive.dispatch.api.DispatchDtos.OfferAcceptResponse;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.domain.DispatchJobStatus;
import com.tomatolive.dispatch.domain.DispatchOffer;
import com.tomatolive.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.dispatch.domain.OrderAssignment;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.dispatch.repository.DispatchOfferRepository;
import com.tomatolive.dispatch.repository.OrderAssignmentRepository;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.rider.domain.AvailabilityStatus;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.rider.repository.RiderRepository;
import com.tomatolive.security.UserPrincipal;
import com.tomatolive.tracking.event.TrackingEvent;
import com.tomatolive.user.domain.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final DispatchJobRepository jobRepository;
    private final DispatchOfferRepository offerRepository;
    private final OrderAssignmentRepository assignmentRepository;
    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RiderGeoIndex riderGeoIndex;
    private final ApplicationEventPublisher eventPublisher;
    private final AppProperties appProperties;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public DispatchService(
            DispatchJobRepository jobRepository,
            DispatchOfferRepository offerRepository,
            OrderAssignmentRepository assignmentRepository,
            OrderRepository orderRepository,
            RiderRepository riderRepository,
            RiderGeoIndex riderGeoIndex,
            ApplicationEventPublisher eventPublisher,
            AppProperties appProperties,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.jobRepository = jobRepository;
        this.offerRepository = offerRepository;
        this.assignmentRepository = assignmentRepository;
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.riderGeoIndex = riderGeoIndex;
        this.eventPublisher = eventPublisher;
        this.appProperties = appProperties;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public DispatchJob enqueueForOrder(Long orderId) {
        return jobRepository.findByOrderId(orderId).orElseGet(() -> {
            Instant now = Instant.now(clock);
            DispatchJob saved = jobRepository.save(new DispatchJob(orderId, now));
            log.info("Enqueued dispatch job {} for READY order {}", saved.getId(), orderId);
            return saved;
        });
    }

    @Transactional
    public void cancelDispatchForOrder(Long orderId) {
        Instant now = Instant.now(clock);
        jobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
            if (job.getStatus() == DispatchJobStatus.QUEUED || job.getStatus() == DispatchJobStatus.OFFERING) {
                job.markCancelled();
            }
        });
        List<DispatchOffer> pending = offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING);
        for (DispatchOffer offer : pending) {
            offer.cancel(now);
        }
    }

    /**
     * Attempts to send the next distance-ranked offer for a QUEUED dispatch job.
     * Uses deterministic lock ordering: Order -> DispatchJob -> Rider.
     * Wrapped in TransactionTemplate so self-invocation from sweep/acceptOffer always runs transactionally.
     */
    public boolean processJob(Long orderId) {
        Boolean result = txTemplate.execute(status -> processJobInternal(orderId));
        return Boolean.TRUE.equals(result);
    }

    private boolean processJobInternal(Long orderId) {
        Instant now = Instant.now(clock);
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.READY || order.getAssignedRider() != null) {
            jobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
                if (order == null || order.getStatus() != OrderStatus.READY) {
                    job.markCancelled();
                } else {
                    job.markAssigned();
                }
            });
            return false;
        }

        DispatchJob job = jobRepository.findByOrderIdForUpdate(orderId).orElse(null);
        if (job == null || job.getStatus() != DispatchJobStatus.QUEUED) {
            return false;
        }

        if (job.getAttemptCount() >= appProperties.dispatch().maxAttempts()) {
            job.markExhausted("Max dispatch attempts reached");
            log.warn("Dispatch job {} for order {} exhausted after {} attempts",
                    job.getId(), orderId, job.getAttemptCount());
            return false;
        }

        // Prevent duplicate simultaneous pending offers for the same order
        if (offerRepository.existsByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING)) {
            return false;
        }

        Set<Long> alreadyOffered = new HashSet<>(offerRepository.findOfferedRiderIdsByOrderId(orderId));
        double pickupLat = order.getRestaurant().getLatitude().doubleValue();
        double pickupLng = order.getRestaurant().getLongitude().doubleValue();

        List<RiderGeoIndex.NearbyRider> candidates = riderGeoIndex.findNearbyOnlineRiders(
                pickupLat,
                pickupLng,
                appProperties.dispatch().searchRadiusKm(),
                appProperties.dispatch().maxCandidates()
        );

        long offlineSeconds = appProperties.dispatch().riderOfflineSeconds();
        for (RiderGeoIndex.NearbyRider candidate : candidates) {
            if (alreadyOffered.contains(candidate.riderId())) {
                continue;
            }
            Rider rider = riderRepository.findByIdForUpdate(candidate.riderId()).orElse(null);
            if (rider == null) {
                riderGeoIndex.removeRiderFromGeo(candidate.riderId());
                continue;
            }
            if (!rider.isOnlineAt(now, offlineSeconds)) {
                rider.markOffline();
                riderGeoIndex.removeRiderFromGeo(rider.getId());
                continue;
            }
            if (!rider.hasRemainingCapacity()) {
                riderGeoIndex.removeRiderFromGeo(rider.getId());
                continue;
            }
            long activePendingOffers = offerRepository.countActivePendingOffersForRider(
                    rider.getId(), DispatchOfferStatus.PENDING, now
            );
            if (rider.getActiveOrderCount() + activePendingOffers >= rider.getMaxCapacity()) {
                continue;
            }

            Instant expiresAt = now.plusSeconds(appProperties.dispatch().offerTtlSeconds());
            try {
                DispatchOffer offer = offerRepository.saveAndFlush(new DispatchOffer(
                        job.getId(),
                        order.getId(),
                        rider.getId(),
                        candidate.distanceMeters(),
                        expiresAt
                ));
                job.markOffering(expiresAt);
                log.info("Sent dispatch offer {} for order {} to rider {} (distance={}m, expiresAt={})",
                        offer.getId(), order.getId(), rider.getId(), Math.round(candidate.distanceMeters()), expiresAt);
                eventPublisher.publishEvent(new TrackingEvent(
                        "dispatch_offer_sent",
                        order.getId(),
                        order.getStatus(),
                        null,
                        null,
                        null,
                        "Dispatch offer sent to nearby rider",
                        now
                ));
                return true;
            } catch (DataIntegrityViolationException ex) {
                log.debug("Skipping duplicate offer attempt for order {} rider {}", order.getId(), rider.getId());
            }
        }

        // No eligible rider available right now; retry after configured delay
        job.requeue(now.plusSeconds(appProperties.dispatch().retryDelaySeconds()), "No eligible nearby rider available");
        return false;
    }

    /**
     * Expires timed-out PENDING offers, requeues their jobs, and processes due QUEUED jobs.
     */
    public void sweepExpiredOffersAndDispatch() {
        Instant now = Instant.now(clock);

        // 1. Mark stale online riders (no location update for 60s) OFFLINE
        List<Long> staleRiderIds = txTemplate.execute(status -> {
            Instant cutoff = now.minusSeconds(appProperties.dispatch().riderOfflineSeconds());
            List<Rider> stale = riderRepository.findStaleOnlineRiders(AvailabilityStatus.ONLINE, cutoff);
            for (Rider r : stale) {
                r.markOffline();
            }
            return stale.stream().map(Rider::getId).toList();
        });
        if (staleRiderIds != null) {
            for (Long riderId : staleRiderIds) {
                riderGeoIndex.removeRiderFromGeo(riderId);
            }
        }

        // 2. Expire timed-out offers (> 30s) and requeue jobs for next eligible rider
        List<Long> expiredOrderIds = txTemplate.execute(status -> {
            List<DispatchOffer> expired = offerRepository.findExpiredPendingOffers(DispatchOfferStatus.PENDING, now);
            Set<Long> affectedOrders = new HashSet<>();
            for (DispatchOffer offer : expired) {
                Order order = orderRepository.findByIdForUpdate(offer.getOrderId()).orElse(null);
                DispatchJob job = jobRepository.findByOrderIdForUpdate(offer.getOrderId()).orElse(null);
                DispatchOffer lockedOffer = offerRepository.findByIdForUpdate(offer.getId()).orElse(null);
                if (lockedOffer == null || lockedOffer.getStatus() != DispatchOfferStatus.PENDING) {
                    continue;
                }
                if (!lockedOffer.isExpiredAt(now)) {
                    continue;
                }
                lockedOffer.expire(now);
                log.info("Expired dispatch offer {} for order {} (rider {})",
                        lockedOffer.getId(), lockedOffer.getOrderId(), lockedOffer.getRiderId());
                if (order != null && order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null && job != null) {
                    job.requeue(now, "Offer expired after " + appProperties.dispatch().offerTtlSeconds() + "s");
                    affectedOrders.add(order.getId());
                }
            }
            return affectedOrders.stream().toList();
        });

        if (expiredOrderIds != null) {
            for (Long orderId : expiredOrderIds) {
                try {
                    processJob(orderId);
                } catch (RuntimeException ex) {
                    log.warn("Error re-dispatching order {} after offer expiry: {}", orderId, ex.getMessage());
                }
            }
        }

        // 3. Process due QUEUED jobs
        List<Long> dueOrderIds = txTemplate.execute(status ->
                jobRepository.findDueJobs(DispatchJobStatus.QUEUED, now).stream()
                        .map(DispatchJob::getOrderId)
                        .toList()
        );
        if (dueOrderIds != null) {
            for (Long orderId : dueOrderIds) {
                try {
                    processJob(orderId);
                } catch (RuntimeException ex) {
                    log.warn("Error processing dispatch job for order {}: {}", orderId, ex.getMessage());
                }
            }
        }
    }

    /**
     * Concurrency-safe offer acceptance.
     * Guarantees:
     * - Deterministic lock order: Order -> DispatchJob -> Rider -> DispatchOffer
     * - Strict 30s timeout enforcement (marks offer EXPIRED and requeues even on rejection)
     * - DB-level UNIQUE constraints on accepted_order_id and order_assignments.order_id
     * - Carrying capacity never exceeded
     */
    public OfferAcceptResponse acceptOffer(Long riderId, Long offerId, UserPrincipal principal) {
        assertRiderAccess(riderId, principal);

        // Quick non-locking read to discover orderId for deterministic lock acquisition
        DispatchOffer lookup = offerRepository.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found: " + offerId));
        if (!lookup.getRiderId().equals(riderId)) {
            throw new ForbiddenException("Offer " + offerId + " does not belong to rider " + riderId);
        }

        // Execute inside TransactionTemplate so expiry state commits cleanly before throwing ConflictException
        AcceptOutcome outcome = txTemplate.execute(status -> acceptOfferInternal(riderId, offerId, lookup.getOrderId()));
        if (outcome == null) {
            throw new ConflictException("Could not accept offer " + offerId);
        }

        if (outcome.expiredRequeueOrderId() != null) {
            // Immediately try next eligible rider after commit
            try {
                processJob(outcome.expiredRequeueOrderId());
            } catch (RuntimeException ex) {
                log.warn("Failed to immediately re-dispatch order {} after expired accept attempt",
                        outcome.expiredRequeueOrderId(), ex);
            }
            throw new ConflictException(outcome.errorMessage());
        }

        if (outcome.errorMessage() != null) {
            throw new ConflictException(outcome.errorMessage());
        }

        return outcome.response();
    }

    private record AcceptOutcome(OfferAcceptResponse response, String errorMessage, Long expiredRequeueOrderId) {}

    private AcceptOutcome acceptOfferInternal(Long riderId, Long offerId, Long orderId) {
        Instant now = Instant.now(clock);

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        DispatchJob job = jobRepository.findByOrderIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch job not found for order: " + orderId));
        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider not found: " + riderId));
        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found: " + offerId));

        if (!offer.getRiderId().equals(riderId)) {
            throw new ForbiddenException("Offer " + offerId + " does not belong to rider " + riderId);
        }

        if (offer.getStatus() != DispatchOfferStatus.PENDING) {
            return new AcceptOutcome(null, "Offer is no longer pending (current status: " + offer.getStatus() + ")", null);
        }

        // Strict 30s expiration check
        if (offer.isExpiredAt(now)) {
            offer.expire(now);
            Long requeueId = null;
            if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null) {
                job.requeue(now, "Offer expired upon acceptance attempt");
                requeueId = order.getId();
            }
            return new AcceptOutcome(null, "Offer has expired", requeueId);
        }

        if (order.getStatus() != OrderStatus.READY) {
            offer.cancel(now);
            return new AcceptOutcome(null, "Order is no longer READY for pickup (current status: " + order.getStatus() + ")", null);
        }

        if (order.getAssignedRider() != null || assignmentRepository.existsByOrderId(order.getId())) {
            offer.cancel(now);
            return new AcceptOutcome(null, "Order has already been assigned to another rider", null);
        }

        if (!rider.isOnlineAt(now, appProperties.dispatch().riderOfflineSeconds())) {
            rider.markOffline();
            riderGeoIndex.removeRiderFromGeo(rider.getId());
            return new AcceptOutcome(null, "Rider is OFFLINE (no recent location update within "
                    + appProperties.dispatch().riderOfflineSeconds() + "s)", null);
        }

        if (!rider.hasRemainingCapacity()) {
            riderGeoIndex.removeRiderFromGeo(rider.getId());
            return new AcceptOutcome(null, "Rider has reached maximum carrying capacity (" + rider.getMaxCapacity() + ")", null);
        }

        // Perform atomic assignment protected by DB unique constraints & check constraints
        offer.accept(now);
        offerRepository.flush();
        assignmentRepository.saveAndFlush(new OrderAssignment(order.getId(), rider.getId(), offer.getId(), now));
        order.assignRider(rider);
        rider.incrementActiveOrders();
        job.markAssigned();

        // Cancel any other pending offers for this order defensively
        List<DispatchOffer> otherOffers = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING);
        for (DispatchOffer other : otherOffers) {
            if (!other.getId().equals(offer.getId())) {
                other.cancel(now);
            }
        }

        if (!rider.hasRemainingCapacity()) {
            riderGeoIndex.removeRiderFromGeo(rider.getId());
        }

        eventPublisher.publishEvent(new TrackingEvent(
                "rider_assigned",
                order.getId(),
                order.getStatus(),
                rider.getId(),
                rider.getLastLatitude() != null ? rider.getLastLatitude().doubleValue() : null,
                rider.getLastLongitude() != null ? rider.getLastLongitude().doubleValue() : null,
                "Rider assigned to order",
                now
        ));

        log.info("Order {} assigned to rider {} via offer {}", order.getId(), rider.getId(), offer.getId());

        return new AcceptOutcome(
                new OfferAcceptResponse(
                        offer.getId(),
                        order.getId(),
                        rider.getId(),
                        offer.getStatus(),
                        now,
                        rider.getActiveOrderCount(),
                        rider.getMaxCapacity()
                ),
                null,
                null
        );
    }

    public DispatchOfferResponse rejectOffer(Long riderId, Long offerId, UserPrincipal principal) {
        assertRiderAccess(riderId, principal);
        DispatchOffer lookup = offerRepository.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found: " + offerId));
        if (!lookup.getRiderId().equals(riderId)) {
            throw new ForbiddenException("Offer " + offerId + " does not belong to rider " + riderId);
        }

        record RejectOutcome(DispatchOfferResponse response, Long requeueOrderId) {}
        RejectOutcome outcome = txTemplate.execute(status -> {
            Instant now = Instant.now(clock);
            Order order = orderRepository.findByIdForUpdate(lookup.getOrderId())
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + lookup.getOrderId()));
            DispatchJob job = jobRepository.findByOrderIdForUpdate(lookup.getOrderId()).orElse(null);
            DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found: " + offerId));

            if (offer.getStatus() != DispatchOfferStatus.PENDING) {
                throw new ConflictException("Offer is no longer pending (current status: " + offer.getStatus() + ")");
            }

            offer.reject(now);
            Long requeueOrderId = null;
            if (order.getStatus() == OrderStatus.READY && order.getAssignedRider() == null && job != null) {
                job.requeue(now, "Offer rejected by rider " + riderId);
                requeueOrderId = order.getId();
            }
            return new RejectOutcome(toOfferResponse(offer, order, now), requeueOrderId);
        });

        if (outcome != null && outcome.requeueOrderId() != null) {
            try {
                processJob(outcome.requeueOrderId());
            } catch (RuntimeException ex) {
                log.warn("Failed to immediately re-dispatch order {} after rejection", outcome.requeueOrderId(), ex);
            }
        }
        return outcome != null ? outcome.response() : null;
    }

    @Transactional
    public List<DispatchOfferResponse> getOffersForRider(Long riderId, DispatchOfferStatus statusFilter, UserPrincipal principal) {
        assertRiderAccess(riderId, principal);
        if (!riderRepository.existsById(riderId)) {
            throw new ResourceNotFoundException("Rider not found: " + riderId);
        }
        Instant now = Instant.now(clock);

        List<DispatchOffer> offers = statusFilter == null
                ? offerRepository.findByRiderIdOrderByCreatedAtDesc(riderId)
                : offerRepository.findByRiderIdAndStatusOrderByCreatedAtDesc(riderId, statusFilter);

        return offers.stream().map(offer -> {
            if (offer.getStatus() == DispatchOfferStatus.PENDING && offer.isExpiredAt(now)) {
                offer.expire(now);
                jobRepository.findByOrderIdForUpdate(offer.getOrderId()).ifPresent(job -> {
                    if (job.getStatus() == DispatchJobStatus.OFFERING) {
                        job.requeue(now, "Offer expired");
                    }
                });
            }
            Order order = orderRepository.findById(offer.getOrderId()).orElse(null);
            return toOfferResponse(offer, order, now);
        }).filter(resp -> statusFilter == null || resp.status() == statusFilter).toList();
    }

    public void assertRiderAccess(Long riderId, UserPrincipal principal) {
        if (principal.role() == Role.ADMIN) {
            return;
        }
        if (principal.role() != Role.RIDER) {
            throw new ForbiddenException("Only RIDER or ADMIN accounts can perform rider operations");
        }
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider not found: " + riderId));
        if (!rider.getUser().getId().equals(principal.userId())) {
            throw new ForbiddenException("You can only access your own rider account");
        }
    }

    private DispatchOfferResponse toOfferResponse(DispatchOffer offer, Order order, Instant now) {
        long remaining = offer.getStatus() == DispatchOfferStatus.PENDING
                ? Math.max(0L, Duration.between(now, offer.getExpiresAt()).getSeconds())
                : 0L;
        return new DispatchOfferResponse(
                offer.getId(),
                offer.getOrderId(),
                offer.getRiderId(),
                offer.getStatus(),
                Math.round(offer.getDistanceMeters() * 100.0) / 100.0,
                offer.getExpiresAt(),
                remaining,
                order != null ? order.getRestaurant().getLatitude() : null,
                order != null ? order.getRestaurant().getLongitude() : null,
                order != null ? order.getDeliveryLat() : null,
                order != null ? order.getDeliveryLng() : null,
                order != null ? order.getTotal() : null,
                offer.getCreatedAt(),
                offer.getRespondedAt()
        );
    }
}
