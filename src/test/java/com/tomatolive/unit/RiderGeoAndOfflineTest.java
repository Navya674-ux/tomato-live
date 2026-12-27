package com.tomatolive.unit;

import com.tomatolive.dispatch.domain.DispatchOffer;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.user.domain.Role;
import com.tomatolive.user.domain.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RiderGeoAndOfflineTest {

    @Test
    void riderBecomesOfflineAfterSixtySecondsWithoutLocationUpdate() {
        User user = new User("rider@example.com", "hash", "Rider One", Role.RIDER);
        Rider rider = new Rider(user, "BIKE", 2);
        Instant t0 = Instant.parse("2026-12-26T12:00:00Z");

        assertThat(rider.isOnlineAt(t0, 60)).isFalse();

        rider.updateLocation(new BigDecimal("12.9716"), new BigDecimal("77.5946"), t0);
        assertThat(rider.isOnlineAt(t0.plusSeconds(60), 60)).isTrue();
        assertThat(rider.isOnlineAt(t0.plusSeconds(61), 60)).isFalse();
    }

    @Test
    void riderCarryingCapacityCannotBeExceeded() {
        User user = new User("rider2@example.com", "hash", "Rider Two", Role.RIDER);
        Rider rider = new Rider(user, "SCOOTER", 1);

        assertThat(rider.hasRemainingCapacity()).isTrue();
        rider.incrementActiveOrders();
        assertThat(rider.hasRemainingCapacity()).isFalse();
        assertThatThrownBy(rider::incrementActiveOrders).isInstanceOf(IllegalStateException.class);
        rider.decrementActiveOrders();
        assertThat(rider.hasRemainingCapacity()).isTrue();
    }

    @Test
    void offerExpiresStrictlyAfterThirtySeconds() {
        Instant t0 = Instant.parse("2026-12-26T12:00:00Z");
        DispatchOffer offer = new DispatchOffer(1L, 10L, 5L, 250.0, t0.plusSeconds(30));

        assertThat(offer.isExpiredAt(t0.plusSeconds(30))).isFalse();
        assertThat(offer.isExpiredAt(t0.plusSeconds(31))).isTrue();
    }
}
