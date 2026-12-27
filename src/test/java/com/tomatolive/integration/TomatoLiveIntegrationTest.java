package com.tomatolive.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.payment.service.PaymentWebhookService;
import com.tomatolive.tracking.pubsub.RedisTrackingPublisher;
import com.tomatolive.tracking.pubsub.RedisTrackingSubscriber;
import com.tomatolive.tracking.service.TrackingTicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TomatoLiveIntegrationTest {

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-12-26T12:00:00Z"));
        }
    }

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            current.set(instant);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(i -> i.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MutableClock testClock;

    @Autowired
    private com.tomatolive.dispatch.service.DispatchService dispatchService;

    @MockitoBean
    private RiderGeoIndex riderGeoIndex;

    @MockitoBean
    private RedisTrackingPublisher redisTrackingPublisher;

    @MockitoBean
    private RedisTrackingSubscriber redisTrackingSubscriber;

    @MockitoBean
    private RedisMessageListenerContainer redisMessageListenerContainer;

    @MockitoBean
    private TrackingTicketService trackingTicketService;

    private final Map<Long, RiderGeoIndex.LiveLocation> geoStore = new ConcurrentHashMap<>();

    @BeforeEach
    void setupGeoBackingStore() {
        geoStore.clear();
        testClock.set(Instant.parse("2026-12-26T12:00:00Z"));

        doAnswer(inv -> {
            Long riderId = inv.getArgument(0);
            double lat = inv.getArgument(1);
            double lng = inv.getArgument(2);
            Instant updatedAt = inv.getArgument(3);
            boolean eligible = inv.getArgument(4);
            if (eligible) {
                geoStore.put(riderId, new RiderGeoIndex.LiveLocation(lat, lng, updatedAt));
            } else {
                geoStore.remove(riderId);
            }
            return null;
        }).when(riderGeoIndex).updateRiderLocation(anyLong(), anyDouble(), anyDouble(), any(), org.mockito.ArgumentMatchers.anyBoolean());

        doAnswer(inv -> {
            geoStore.remove(inv.getArgument(0));
            return null;
        }).when(riderGeoIndex).removeRiderFromGeo(anyLong());

        when(riderGeoIndex.getLiveLocation(anyLong())).thenAnswer(inv ->
                Optional.ofNullable(geoStore.get(inv.getArgument(0))));

        when(riderGeoIndex.findNearbyOnlineRiders(anyDouble(), anyDouble(), anyDouble(), anyInt()))
                .thenAnswer(inv -> {
                    double cLat = inv.getArgument(0);
                    double cLng = inv.getArgument(1);
                    double radiusMeters = ((double) inv.getArgument(2)) * 1000.0;
                    int limit = inv.getArgument(3);
                    return geoStore.entrySet().stream()
                            .filter(e -> !e.getValue().updatedAt().isBefore(testClock.instant().minusSeconds(60)))
                            .map(e -> new RiderGeoIndex.NearbyRider(
                                    e.getKey(),
                                    haversineMeters(cLat, cLng, e.getValue().latitude(), e.getValue().longitude()),
                                    e.getValue().latitude(),
                                    e.getValue().longitude()
                            ))
                            .filter(r -> r.distanceMeters() <= radiusMeters)
                            .sorted(Comparator.comparingDouble(RiderGeoIndex.NearbyRider::distanceMeters))
                            .limit(limit)
                            .toList();
                });
    }

    @Test
    void fullEndToEndOrderDispatchLifecyclePaymentAndSupport() throws Exception {
        // 1. Provision actors using the exact mandatory POST /api/eval/actors contract
        JsonNode evalBatch = createEvalBatch(2, 1, 1, 12.9716, 77.5946, 2);

        // Verify exact contract shape: string IDs, capacity on riders, no extra fields
        assertThat(evalBatch.size()).isEqualTo(3);
        assertThat(evalBatch.get("riders")).hasSize(2);
        assertThat(evalBatch.get("restaurants")).hasSize(1);
        assertThat(evalBatch.get("customers")).hasSize(1);
        assertThat(evalBatch.get("riders").get(0).size()).isEqualTo(3);
        assertThat(evalBatch.get("riders").get(0).get("id").isTextual()).isTrue();
        assertThat(evalBatch.get("riders").get(0).get("capacity").asInt()).isEqualTo(2);
        assertThat(evalBatch.get("restaurants").get(0).size()).isEqualTo(2);
        assertThat(evalBatch.get("restaurants").get(0).get("id").isTextual()).isTrue();
        assertThat(evalBatch.get("customers").get(0).size()).isEqualTo(2);
        assertThat(evalBatch.get("customers").get(0).get("id").isTextual()).isTrue();

        JsonNode restaurant = evalBatch.get("restaurants").get(0);
        JsonNode customer = evalBatch.get("customers").get(0);
        JsonNode nearRider = evalBatch.get("riders").get(0);
        JsonNode farRider = evalBatch.get("riders").get(1);

        String restToken = restaurant.get("token").asText();
        String custToken = customer.get("token").asText();
        String nearToken = nearRider.get("token").asText();
        String farToken = farRider.get("token").asText();
        long restaurantId = Long.parseLong(restaurant.get("id").asText());
        long nearRiderId = Long.parseLong(nearRider.get("id").asText());
        long farRiderId = Long.parseLong(farRider.get("id").asText());

        // Fetch seeded default menu item via GET /api/restaurants/{id}/menu (price=250.00)
        MvcResult menuRes = mockMvc.perform(get("/api/restaurants/{id}/menu", restaurantId))
                .andExpect(status().isOk())
                .andReturn();
        long menuItemId = objectMapper.readTree(menuRes.getResponse().getContentAsString()).get(0).get("id").asLong();

        // 2. Refresh rider locations via POST /api/riders/{id}/location
        updateLocation(nearRiderId, nearToken, 12.9720, 77.5950);
        updateLocation(farRiderId, farToken, 12.9900, 77.6100);

        // 3. Place order idempotently (subtotal=500, delivery=35, tax=25 -> total=560.00)
        String orderBody = """
                {"restaurantId":%d,"items":[{"menuItemId":%d,"quantity":2}],
                 "deliveryAddress":"MG Road 10","deliveryLat":12.9750,"deliveryLng":77.6000}
                """.formatted(restaurantId, menuItemId);

        MvcResult createdRes = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(560.00))
                .andReturn();
        long orderId = objectMapper.readTree(createdRes.getResponse().getContentAsString()).get("id").asLong();

        // Replay with identical key & payload returns SAME order ID
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(560.00));

        // Reuse key with DIFFERENT payload -> 409 custom error envelope
        String alteredOrderBody = """
                {"restaurantId":%d,"items":[{"menuItemId":%d,"quantity":3}],
                 "deliveryAddress":"MG Road 10","deliveryLat":12.9750,"deliveryLng":77.6000}
                """.formatted(restaurantId, menuItemId);
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", "idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(alteredOrderBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.path").value("/api/orders"));

        // 4. Payment webhook HMAC verification + amount mismatch + idempotency
        String mismatchPayload = """
                {"eventId":"evt-bad","orderId":%d,"eventType":"PAYMENT_SUCCEEDED","amount":100.00,"paymentReference":"ref-1"}
                """.formatted(orderId);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Webhook-Signature", PaymentWebhookService.computeHmacSha256(mismatchPayload, "test-webhook-secret-key"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mismatchPayload))
                .andExpect(status().isConflict());

        String validPayment = """
                {"eventId":"evt-ok-1","orderId":%d,"eventType":"PAYMENT_SUCCEEDED","amount":560.00,"paymentReference":"ref-ok"}
                """.formatted(orderId);
        String validSig = PaymentWebhookService.computeHmacSha256(validPayment, "test-webhook-secret-key");
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Webhook-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayment))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.duplicate").value(false));

        // Duplicate webhook ignored safely
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Webhook-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayment))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        // 5. Transition PLACED -> ACCEPTED -> READY
        updateStatus(orderId, restToken, "ACCEPTED");
        updateStatus(orderId, restToken, "READY");

        // Trigger sweep synchronously in test (scheduling disabled)
        dispatchService.sweepExpiredOffersAndDispatch();

        // Nearest rider MUST receive the offer first
        JsonNode nearOffers = getOffers(nearRiderId, nearToken);
        assertThat(nearOffers).hasSize(1);
        long firstOfferId = nearOffers.get(0).get("id").asLong();
        assertThat(nearOffers.get(0).get("status").asText()).isEqualTo("PENDING");
        assertThat(getOffers(farRiderId, farToken)).isEmpty();

        // 6. Test 30-second offer expiration -> reject late accept & dispatch to NEXT rider!
        testClock.advanceSeconds(31);
        // Keep far rider online (near rider updated at t0, still <= 60s)
        updateLocation(farRiderId, farToken, 12.9900, 77.6100);

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", nearRiderId, firstOfferId)
                        .header("Authorization", "Bearer " + nearToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Offer has expired"));

        // Far rider now has the PENDING offer!
        JsonNode farOffers = getOffers(farRiderId, farToken);
        assertThat(farOffers).hasSize(1);
        long secondOfferId = farOffers.get(0).get("id").asLong();
        assertThat(farOffers.get(0).get("status").asText()).isEqualTo("PENDING");

        // 7. Concurrent acceptance race on secondOfferId: exactly ONE succeeds, all others get 409!
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threads);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Integer> codes = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    startGate.await();
                    int code = mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", farRiderId, secondOfferId)
                                    .header("Authorization", "Bearer " + farToken))
                            .andReturn().getResponse().getStatus();
                    codes.add(code);
                    if (code == 200) successes.incrementAndGet();
                    else if (code == 409) conflicts.incrementAndGet();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    doneGate.countDown();
                }
            });
        }
        startGate.countDown();
        doneGate.await();
        pool.shutdown();

        assertThat(successes.get()).as("HTTP codes: " + codes).isEqualTo(1);
        assertThat(conflicts.get()).as("HTTP codes: " + codes).isEqualTo(threads - 1);

        // 8. Rider picks up & delivers order
        updateStatus(orderId, farToken, "PICKED_UP");
        updateStatus(orderId, farToken, "DELIVERED");

        // Verify GET /api/orders/{id} returns mandatory id, status, total
        mockMvc.perform(get("/api/orders/{id}", orderId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.total").value(560.00))
                .andExpect(jsonPath("$.assignedRiderId").value(farRiderId));

        // 9. Support endpoint grounded in real DB state
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Can I cancel my order?\",\"orderId\":" + orderId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId))
                .andExpect(jsonPath("$.orderStatus").value("DELIVERED"))
                .andExpect(jsonPath("$.cancellable").value(false));

        // 10. SSE track endpoint requires auth header or valid ticket
        mockMvc.perform(get("/api/orders/{id}/track", orderId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Authenticated SSE track returns event stream snapshot
        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsMissingIdempotencyKeyAndInvalidInputWithStandardErrorJson() throws Exception {
        JsonNode batch = createEvalBatch(0, 0, 1, 12.9716, 77.5946, 2);
        String token = batch.get("customers").get(0).get("token").asText();

        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"restaurantId\":1,\"items\":[{\"menuItemId\":1,\"quantity\":1}],\"deliveryAddress\":\"A\",\"deliveryLat\":12.9,\"deliveryLng\":77.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Missing required header: Idempotency-Key"))
                .andExpect(jsonPath("$.path").value("/api/orders"));
    }

    @Test
    void evalEndpointRequiresValidXEvalKeyAndValidPayload() throws Exception {
        String validBody = """
                {"riders":1,"restaurants":1,"customers":1,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}
                """;
        // Missing X-Eval-Key -> 401
        mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.path").value("/api/eval/actors"));

        // Wrong X-Eval-Key -> 401
        mockMvc.perform(post("/api/eval/actors")
                        .header("X-Eval-Key", "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Invalid payload -> 400
        mockMvc.perform(post("/api/eval/actors")
                        .header("X-Eval-Key", "test-eval-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"riders\":-1,\"restaurants\":1,\"customers\":1,\"near\":{\"lat\":12.97,\"lng\":77.59},\"rider_capacity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void customerCannotAccessAnotherCustomersOrder() throws Exception {
        JsonNode batch = createEvalBatch(0, 1, 2, 12.97, 77.59, 2);
        long restId = Long.parseLong(batch.get("restaurants").get(0).get("id").asText());
        String aliceToken = batch.get("customers").get(0).get("token").asText();
        String malloryToken = batch.get("customers").get(1).get("token").asText();
        long menuItemId = getFirstMenuItemId(restId);

        String body = """
                {"restaurantId":%d,"items":[{"menuItemId":%d,"quantity":1}],
                 "deliveryAddress":"Street 1","deliveryLat":12.97,"deliveryLng":77.59}
                """.formatted(restId, menuItemId);

        MvcResult res = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "alice-order-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        long orderId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(get("/api/orders/{id}", orderId)
                        .header("Authorization", "Bearer " + malloryToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void carryingCapacityPreventsAssigningSecondOrderWhenMaxCapacityIsOne() throws Exception {
        JsonNode batch = createEvalBatch(1, 1, 1, 12.97, 77.59, 1);
        String restTok = batch.get("restaurants").get(0).get("token").asText();
        String custTok = batch.get("customers").get(0).get("token").asText();
        String riderTok = batch.get("riders").get(0).get("token").asText();
        long restId = Long.parseLong(batch.get("restaurants").get(0).get("id").asText());
        long riderId = Long.parseLong(batch.get("riders").get(0).get("id").asText());
        assertThat(batch.get("riders").get(0).get("capacity").asInt()).isEqualTo(1);
        long itemId = getFirstMenuItemId(restId);

        updateLocation(riderId, riderTok, 12.9701, 77.5901);

        long o1 = placeOrder(custTok, restId, itemId, "cap-o1");
        long o2 = placeOrder(custTok, restId, itemId, "cap-o2");

        updateStatus(o1, restTok, "ACCEPTED");
        updateStatus(o1, restTok, "READY");
        updateStatus(o2, restTok, "ACCEPTED");
        updateStatus(o2, restTok, "READY");

        dispatchService.sweepExpiredOffersAndDispatch();

        JsonNode offers = getOffers(riderId, riderTok);
        assertThat(offers).hasSize(1);
        long offer1 = offers.get(0).get("id").asLong();

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderId, offer1)
                        .header("Authorization", "Bearer " + riderTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderActiveOrderCount").value(1))
                .andExpect(jsonPath("$.riderMaxCapacity").value(1));

        // Second sweep MUST NOT send another offer to the full rider
        dispatchService.sweepExpiredOffersAndDispatch();
        assertThat(getOffers(riderId, riderTok)).hasSize(1);
    }

    private JsonNode createEvalBatch(int riders, int restaurants, int customers, double lat, double lng, int riderCapacity) throws Exception {
        String json = """
                {"riders":%d,"restaurants":%d,"customers":%d,"near":{"lat":%s,"lng":%s},"rider_capacity":%d}
                """.formatted(riders, restaurants, customers, lat, lng, riderCapacity);
        MvcResult res = mockMvc.perform(post("/api/eval/actors")
                        .header("X-Eval-Key", "test-eval-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private long getFirstMenuItemId(long restaurantId) throws Exception {
        MvcResult menuRes = mockMvc.perform(get("/api/restaurants/{id}/menu", restaurantId))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(menuRes.getResponse().getContentAsString()).get(0).get("id").asLong();
    }

    private void updateLocation(long riderId, String token, double lat, double lng) throws Exception {
        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":" + lat + ",\"longitude\":" + lng + "}"))
                .andExpect(status().isOk());
    }

    private long placeOrder(String token, long restId, long itemId, String key) throws Exception {
        String body = """
                {"restaurantId":%d,"items":[{"menuItemId":%d,"quantity":1}],
                 "deliveryAddress":"Street 9","deliveryLat":12.971,"deliveryLng":77.592}
                """.formatted(restId, itemId);
        MvcResult res = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private void updateStatus(long orderId, String token, String status) throws Exception {
        mockMvc.perform(post("/api/orders/{id}/status", orderId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + status + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status));
    }

    private JsonNode getOffers(long riderId, String token) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/riders/{id}/offers", riderId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
