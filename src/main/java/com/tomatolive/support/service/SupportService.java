package com.tomatolive.support.service;

import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.dispatch.domain.DispatchJob;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.dispatch.repository.DispatchJobRepository;
import com.tomatolive.order.domain.Order;
import com.tomatolive.order.domain.OrderStateMachine;
import com.tomatolive.order.repository.OrderRepository;
import com.tomatolive.order.service.OrderAuthorizationService;
import com.tomatolive.security.UserPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Grounded support assistant backed by real order, dispatch, payment, and Redis location state.
 */
@Service
public class SupportService {

    private final OrderRepository orderRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final OrderAuthorizationService authorizationService;
    private final RiderGeoIndex riderGeoIndex;
    private final Clock clock;

    public SupportService(
            OrderRepository orderRepository,
            DispatchJobRepository dispatchJobRepository,
            OrderAuthorizationService authorizationService,
            RiderGeoIndex riderGeoIndex,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.authorizationService = authorizationService;
        this.riderGeoIndex = riderGeoIndex;
        this.clock = clock;
    }

    public record SupportAnswer(
            String answer,
            Long orderId,
            String orderStatus,
            String paymentStatus,
            boolean cancellable,
            List<String> references,
            Instant answeredAt
    ) {
    }

    @Transactional(readOnly = true)
    public SupportAnswer ask(String question, Long orderId, UserPrincipal principal) {
        Instant now = Instant.now(clock);
        String q = question.toLowerCase(Locale.ROOT);
        List<String> refs = new ArrayList<>();

        Order order = resolveOrder(orderId, principal);
        if (order == null) {
            return new SupportAnswer(
                    "I could not find an active order associated with your account. " +
                            "Provide an orderId if you want help with a specific order. " +
                            "Cancellation policy: customers may cancel orders while PLACED or ACCEPTED.",
                    null,
                    null,
                    null,
                    false,
                    List.of("POLICY:CANCELLATION"),
                    now
            );
        }

        refs.add("ORDER:" + order.getId());
        boolean cancellable = OrderStateMachine.isCancellableBy(order.getStatus(), principal.role());
        String answer;

        if (q.contains("cancel")) {
            if (cancellable) {
                answer = "Order #" + order.getId() + " is currently " + order.getStatus()
                        + " and can be cancelled by your role (" + principal.role() + "). "
                        + "Use POST /api/orders/" + order.getId() + "/status with status CANCELLED.";
            } else {
                answer = "Order #" + order.getId() + " is currently " + order.getStatus()
                        + " and cannot be cancelled by " + principal.role()
                        + ". Policy: customers may cancel PLACED or ACCEPTED orders; restaurants/admins may cancel before PICKED_UP.";
            }
            refs.add("POLICY:CANCELLATION");
        } else if (q.contains("pay") || q.contains("total") || q.contains("refund") || q.contains("price") || q.contains("bill")) {
            answer = "Order #" + order.getId() + " total is " + order.getTotal()
                    + " (subtotal " + order.getSubtotal() + ", delivery fee " + order.getDeliveryFee()
                    + ", tax " + order.getTax() + "). Payment status: " + order.getPaymentStatus() + ".";
            refs.add("PAYMENT:" + order.getPaymentStatus());
        } else if (q.contains("rider") || q.contains("where") || q.contains("track") || q.contains("location") || q.contains("status") || q.contains("eta")) {
            Optional<DispatchJob> jobOpt = dispatchJobRepository.findByOrderId(order.getId());
            if (order.getAssignedRider() != null) {
                Long riderId = order.getAssignedRider().getId();
                Optional<RiderGeoIndex.LiveLocation> live = riderGeoIndex.getLiveLocation(riderId);
                String locInfo = live
                        .map(l -> String.format(" Latest live location: (%.5f, %.5f) updated at %s.", l.latitude(), l.longitude(), l.updatedAt()))
                        .orElse(" Live GPS update is currently unavailable or stale (>60s).");
                answer = "Order #" + order.getId() + " is " + order.getStatus()
                        + " and assigned to rider #" + riderId + "." + locInfo;
                refs.add("RIDER:" + riderId);
            } else if (jobOpt.isPresent()) {
                DispatchJob job = jobOpt.get();
                answer = "Order #" + order.getId() + " is " + order.getStatus()
                        + ". Dispatch status is " + job.getStatus()
                        + " (attempt " + job.getAttemptCount() + "). Offers expire in 30 seconds before trying the next nearest rider.";
                refs.add("DISPATCH_JOB:" + job.getId());
            } else {
                answer = "Order #" + order.getId() + " is currently " + order.getStatus()
                        + ". Rider dispatch begins automatically once the order becomes READY.";
            }
        } else {
            answer = "Order #" + order.getId() + " is currently " + order.getStatus()
                    + " with payment status " + order.getPaymentStatus()
                    + " and total " + order.getTotal() + ". "
                    + (cancellable ? "Cancellation is currently available." : "Cancellation is no longer available for your role.");
        }

        return new SupportAnswer(
                answer,
                order.getId(),
                order.getStatus().name(),
                order.getPaymentStatus().name(),
                cancellable,
                refs,
                now
        );
    }

    private Order resolveOrder(Long orderId, UserPrincipal principal) {
        if (orderId != null) {
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
            authorizationService.assertCanViewOrder(order, principal);
            return order;
        }
        return orderRepository.findTopByCustomerIdOrderByCreatedAtDesc(principal.userId()).orElse(null);
    }
}
