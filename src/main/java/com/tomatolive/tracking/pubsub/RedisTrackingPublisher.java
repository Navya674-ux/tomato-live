package com.tomatolive.tracking.pubsub;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.tracking.event.TrackingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;

@Component
public class RedisTrackingPublisher {

    private static final Logger log = LoggerFactory.getLogger(RedisTrackingPublisher.class);

    private final StringRedisTemplate redisTemplate;
    private final ChannelTopic trackingChannelTopic;
    private final ObjectMapper objectMapper;

    public RedisTrackingPublisher(
            StringRedisTemplate redisTemplate,
            ChannelTopic trackingChannelTopic,
            ObjectMapper objectMapper
    ) {
        this.redisTemplate = redisTemplate;
        this.trackingChannelTopic = trackingChannelTopic;
        this.objectMapper = objectMapper;
    }

    public void publish(TrackingEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            redisTemplate.convertAndSend(trackingChannelTopic.getTopic(), json);
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize tracking event for order {}", event.orderId(), ex);
        } catch (RuntimeException ex) {
            log.error("Failed to publish tracking event to Redis for order {}", event.orderId(), ex);
        }
    }
}
