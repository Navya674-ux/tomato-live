package com.tomatolive.tracking.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class TrackingHeartbeatScheduler {

    private final SseEmitterRegistry emitterRegistry;

    public TrackingHeartbeatScheduler(SseEmitterRegistry emitterRegistry) {
        this.emitterRegistry = emitterRegistry;
    }

    @Scheduled(fixedDelayString = "${app.tracking.heartbeat-interval-ms:15000}")
    public void heartbeat() {
        emitterRegistry.sendHeartbeats();
    }
}
