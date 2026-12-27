package com.tomatolive.dispatch.redis;

import com.tomatolive.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Redis GEO index and TTL-backed live location store for delivery riders.
 * Location hashes expire automatically after riderOfflineSeconds (60s by default),
 * ensuring stale riders are treated as OFFLINE during dispatch.
 */
@Component
public class RiderGeoIndex {

    private static final Logger log = LoggerFactory.getLogger(RiderGeoIndex.class);

    public static final String GEO_KEY = "tomato:geo:riders:available";
    private static final String LOCATION_KEY_PREFIX = "tomato:rider:location:";

    private final StringRedisTemplate redisTemplate;
    private final AppProperties appProperties;

    public RiderGeoIndex(StringRedisTemplate redisTemplate, AppProperties appProperties) {
        this.redisTemplate = redisTemplate;
        this.appProperties = appProperties;
    }

    public record NearbyRider(Long riderId, double distanceMeters, double latitude, double longitude) {}

    public record LiveLocation(double latitude, double longitude, Instant updatedAt) {}

    public void updateRiderLocation(Long riderId, double latitude, double longitude, Instant updatedAt, boolean eligibleForOffers) {
        String member = String.valueOf(riderId);
        String locKey = LOCATION_KEY_PREFIX + riderId;
        Duration ttl = Duration.ofSeconds(appProperties.dispatch().riderOfflineSeconds());

        redisTemplate.opsForHash().putAll(locKey, Map.of(
                "lat", String.valueOf(latitude),
                "lng", String.valueOf(longitude),
                "updatedAt", updatedAt.toString()
        ));
        redisTemplate.expire(locKey, ttl);

        if (eligibleForOffers) {
            // Redis GEO expects (longitude, latitude)
            redisTemplate.opsForGeo().add(GEO_KEY, new Point(longitude, latitude), member);
        } else {
            removeRiderFromGeo(riderId);
        }
    }

    public void removeRiderFromGeo(Long riderId) {
        redisTemplate.opsForGeo().remove(GEO_KEY, String.valueOf(riderId));
    }

    public Optional<LiveLocation> getLiveLocation(Long riderId) {
        String locKey = LOCATION_KEY_PREFIX + riderId;
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(locKey);
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        try {
            double lat = Double.parseDouble(String.valueOf(entries.get("lat")));
            double lng = Double.parseDouble(String.valueOf(entries.get("lng")));
            Instant updatedAt = Instant.parse(String.valueOf(entries.get("updatedAt")));
            return Optional.of(new LiveLocation(lat, lng, updatedAt));
        } catch (RuntimeException ex) {
            log.warn("Corrupted live location hash for rider {}", riderId, ex);
            return Optional.empty();
        }
    }

    /**
     * Queries Redis GEO for riders within configured radius, ranked strictly by ascending distance.
     * Any member whose live location TTL hash has expired (60s staleness) is pruned and skipped.
     */
    public List<NearbyRider> findNearbyOnlineRiders(double centerLat, double centerLng, double radiusKm, int maxCandidates) {
        Circle circle = new Circle(new Point(centerLng, centerLat), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(maxCandidates);

        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().radius(GEO_KEY, circle, args);
        if (results == null) {
            return List.of();
        }

        List<NearbyRider> riders = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results) {
            RedisGeoCommands.GeoLocation<String> content = result.getContent();
            if (content == null || content.getName() == null) {
                continue;
            }
            Long riderId;
            try {
                riderId = Long.parseLong(content.getName());
            } catch (NumberFormatException ex) {
                continue;
            }

            // Verify live location TTL has not expired (60s offline rule)
            Optional<LiveLocation> live = getLiveLocation(riderId);
            if (live.isEmpty()) {
                removeRiderFromGeo(riderId);
                continue;
            }

            double distanceMeters = result.getDistance() != null
                    ? result.getDistance().in(Metrics.KILOMETERS).getValue() * 1000.0
                    : 0.0;
            Point point = content.getPoint();
            double lat = point != null ? point.getY() : live.get().latitude();
            double lng = point != null ? point.getX() : live.get().longitude();
            riders.add(new NearbyRider(riderId, distanceMeters, lat, lng));
        }
        return riders;
    }
}
