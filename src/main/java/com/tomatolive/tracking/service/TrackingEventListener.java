package com.tomatolive.tracking.service;

import com.tomatolive.order.event.OrderStatusChangedEvent;
import com.tomatolive.tracking.event.TrackingEvent;
import com.tomatolive.tracking.pubsub.RedisTrackingPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class TrackingEventListener {

    private final RedisTrackingPublisher publisher;

    public TrackingEventListener(RedisTrackingPublisher publisher) {
        this.publisher = publisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        publisher.publish(new TrackingEvent(
                "status_update",
                event.orderId(),
                event.toStatus(),
                event.assignedRiderId(),
                null,
                null,
                event.message(),
                event.occurredAt()
        ));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTrackingEvent(TrackingEvent event) {
        publisher.publish(event);
    }
}
