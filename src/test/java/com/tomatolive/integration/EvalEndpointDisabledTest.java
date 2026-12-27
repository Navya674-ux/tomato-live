package com.tomatolive.integration;

import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.tracking.pubsub.RedisTrackingPublisher;
import com.tomatolive.tracking.pubsub.RedisTrackingSubscriber;
import com.tomatolive.tracking.service.TrackingTicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.eval.enabled=false",
        "app.eval.api-key=test-eval-key"
})
class EvalEndpointDisabledTest {

    @Autowired
    private MockMvc mockMvc;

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

    @Test
    void returnsForbiddenWhenEvalFlagIsDisabled() throws Exception {
        mockMvc.perform(post("/api/eval/actors")
                        .header("X-Eval-Key", "test-eval-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders":1,"restaurants":1,"customers":1,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Evaluation endpoints are disabled"))
                .andExpect(jsonPath("$.path").value("/api/eval/actors"));
    }
}
