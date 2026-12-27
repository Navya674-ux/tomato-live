package com.tomatolive.tracking.pubsub;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.tracking.event.TrackingEvent;
import com.tomatolive.tracking.service.SseEmitterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class RedisTrackingSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisTrackingSubscriber.class);

    private final RedisMessageListenerContainer listenerContainer;
    private final ChannelTopic trackingChannelTopic;
    private final ObjectMapper objectMapper;
    private final SseEmitterRegistry emitterRegistry;

    public RedisTrackingSubscriber(
            RedisMessageListenerContainer listenerContainer,
            ChannelTopic trackingChannelTopic,
            ObjectMapper objectMapper,
            SseEmitterRegistry emitterRegistry
    ) {
        this.listenerContainer = listenerContainer;
        this.trackingChannelTopic = trackingChannelTopic;
        this.objectMapper = objectMapper;
        this.emitterRegistry = emitterRegistry;
    }

    @PostConstruct
    public void subscribe() {
        listenerContainer.addMessageListener(this, trackingChannelTopic);
        log.info("Subscribed to Redis tracking channel: {}", trackingChannelTopic.getTopic());
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            TrackingEvent event = objectMapper.readValue(message.getBody(), TrackingEvent.class);
            emitterRegistry.broadcast(event);
        } catch (IOException ex) {
            log.warn("Failed to deserialize tracking event from Redis Pub/Sub", ex);
        }
    }
}
