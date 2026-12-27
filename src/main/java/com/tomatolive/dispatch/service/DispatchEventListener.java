package com.tomatolive.dispatch.service;

import com.tomatolive.order.event.OrderCancelledEvent;
import com.tomatolive.order.event.OrderReadyForDispatchEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class DispatchEventListener {

    private static final Logger log = LoggerFactory.getLogger(DispatchEventListener.class);

    private final DispatchService dispatchService;

    public DispatchEventListener(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    /**
     * Enqueues the DispatchJob inside the same DB transaction so a crash cannot lose it.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onOrderReadyBeforeCommit(OrderReadyForDispatchEvent event) {
        dispatchService.enqueueForOrder(event.orderId());
    }

    /**
     * Triggers immediate distance-ranked offer matching asynchronously after commit.
     */
    @Async("dispatchExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderReadyAfterCommit(OrderReadyForDispatchEvent event) {
        try {
            dispatchService.processJob(event.orderId());
        } catch (RuntimeException ex) {
            log.warn("Immediate dispatch attempt failed for order {}, scheduler will retry: {}",
                    event.orderId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onOrderCancelled(OrderCancelledEvent event) {
        dispatchService.cancelDispatchForOrder(event.orderId());
    }
}
