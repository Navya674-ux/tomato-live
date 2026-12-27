package com.tomatolive.tracking.service;

import com.tomatolive.config.AppProperties;
import com.tomatolive.tracking.event.TrackingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class SseEmitterRegistry {

    private static final Logger log = LoggerFactory.getLogger(SseEmitterRegistry.class);

    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();
    private final AppProperties appProperties;
    private final Clock clock;

    public SseEmitterRegistry(AppProperties appProperties, Clock clock) {
        this.appProperties = appProperties;
        this.clock = clock;
    }

    public SseEmitter register(Long orderId) {
        SseEmitter emitter = new SseEmitter(appProperties.tracking().sseTimeoutMs());
        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> {
            remove(orderId, emitter);
            emitter.complete();
        });
        emitter.onError(err -> {
            log.debug("SSE error for order {}: {}", orderId, err.getMessage());
            remove(orderId, emitter);
        });

        return emitter;
    }

    public void sendToEmitter(Long orderId, SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(payload));
        } catch (IOException | IllegalStateException ex) {
            log.debug("Removing dead SSE emitter for order {}: {}", orderId, ex.getMessage());
            remove(orderId, emitter);
        }
    }

    public void broadcast(TrackingEvent event) {
        List<SseEmitter> emitters = emittersByOrder.get(event.orderId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            sendToEmitter(event.orderId(), emitter, event.eventType(), event);
        }
    }

    public void sendHeartbeats() {
        Instant now = Instant.now(clock);
        emittersByOrder.forEach((orderId, emitters) -> {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event()
                            .name("heartbeat")
                            .data(Map.of("timestamp", now.toString())));
                } catch (IOException | IllegalStateException ex) {
                    remove(orderId, emitter);
                }
            }
        });
    }

    public int activeConnectionCount(Long orderId) {
        List<SseEmitter> emitters = emittersByOrder.get(orderId);
        return emitters == null ? 0 : emitters.size();
    }

    private void remove(Long orderId, SseEmitter emitter) {
        emittersByOrder.computeIfPresent(orderId, (key, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }
}
