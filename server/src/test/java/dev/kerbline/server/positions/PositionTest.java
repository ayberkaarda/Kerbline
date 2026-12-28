package dev.kerbline.server.positions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Track.Verdict;
import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.IntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class PositionTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    Whereabouts whereabouts;

    @Autowired
    TrackStore tracks;

    @Autowired
    MeterRegistry metrics;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    KafkaTemplate<String, byte[]> kafka;

    @Autowired
    KafkaAdmin admin;

    @Autowired
    JsonMapper json;

    private double count(Verdict verdict) {
        return metrics.counter("kerbline.positions", "verdict", verdict.name()).count();
    }

    @Test
    void whatCannotBeBelievedChangesNothing() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        double impossible = count(Verdict.IMPOSSIBLE);
        double old = count(Verdict.OUT_OF_ORDER);
        double twice = count(Verdict.DUPLICATE);
        city.see("P-1", 46.05, now.minusSeconds(20));
        city.see("P-1", 46.0502, now.minusSeconds(10));
        city.see("P-1", 46.0502, now.minusSeconds(10));
        city.see("P-1", 46.0400, now.minusSeconds(15));
        city.see("P-1", 47, now.minusSeconds(8));
        city.see("P-1", 46.0503, now);

        await().until(() -> whereabouts.lastOf("P-1").map(Reading::at).equals(Optional.of(now)));
        assertThat(whereabouts.placeOf("P-1").orElseThrow().latitude()).isEqualTo(46.0503);
        assertThat(count(Verdict.IMPOSSIBLE) - impossible).isEqualTo(1);
        assertThat(count(Verdict.OUT_OF_ORDER) - old).isEqualTo(1);
        assertThat(count(Verdict.DUPLICATE) - twice).isEqualTo(1);
    }

    @Test
    void anInstanceThatStartsLaterKnowsTheSame() {
        city.see("P-2", 46.05);
        await().until(() -> whereabouts.placeOf("P-2").isPresent());

        Whereabouts other = new Whereabouts(tracks, json, Clock.systemUTC());
        assertThat(other.placeOf("P-2")).isEmpty();
        other.reload();
        assertThat(other.lastOf("P-2")).isEqualTo(whereabouts.lastOf("P-2"));
    }

    @Test
    void aBrokenMessageStopsNobody() throws ExecutionException, InterruptedException {
        kafka.send(PositionConfiguration.TOPIC, "P-3", new byte[] {1, 2, 3}).get();
        kafka.send(
                        PositionConfiguration.TOPIC,
                        "P-3",
                        "{\"courierId\":\"P-3\",\"at\":\"2026-12-28T12:00:00Z\",\"latitude\":99,\"longitude\":0}"
                                .getBytes(StandardCharsets.UTF_8))
                .get();
        kafka.send(PositionConfiguration.TOPIC, "P-3", "null".getBytes(StandardCharsets.UTF_8))
                .get();
        kafka.send(
                        PositionConfiguration.TOPIC,
                        "P-3",
                        "{\"courierId\":\"P-3\",\"at\":null,\"latitude\":46,\"longitude\":0}"
                                .getBytes(StandardCharsets.UTF_8))
                .get();
        kafka.send(PositionConfiguration.TOPIC, "P-3", null).get();
        String now = Instant.now().toString();
        for (String key : new String[] {"P-3", null}) {
            kafka.send(
                            PositionConfiguration.TOPIC,
                            key,
                            "{\"courierId\":\"P-other\",\"at\":\"%s\",\"latitude\":46,\"longitude\":14}"
                                    .formatted(now)
                                    .getBytes(StandardCharsets.UTF_8))
                    .get();
        }
        city.see("P-3", 46.05);
        await().until(() -> whereabouts.placeOf("P-3").isPresent());
        assertThat(whereabouts.placeOf("P-other"))
                .as("the key is another courier")
                .isEmpty();
    }

    /** Where somebody was is personal, so nobody keeps it for longer than it is needed. */
    @Test
    void placesAreForgotten() throws ExecutionException, InterruptedException {
        city.see("P-4", 46.05);
        await().until(() -> whereabouts.placeOf("P-4").isPresent());
        List<Long> seconds = redis.execute((RedisCallback<List<Long>>) connection -> connection
                .hashCommands()
                .hTtl("kerbline:tracks".getBytes(StandardCharsets.UTF_8), "P-4".getBytes(StandardCharsets.UTF_8)));
        assertThat(seconds).singleElement().satisfies(left -> assertThat(left).isBetween(1L, 600L));

        ConfigResource topic = new ConfigResource(ConfigResource.Type.TOPIC, PositionConfiguration.TOPIC);
        try (Admin client = Admin.create(admin.getConfigurationProperties())) {
            var config = client.describeConfigs(List.of(topic)).all().get().get(topic);
            assertThat(config.get("retention.ms").value()).isEqualTo("86400000");
            assertThat(config.get("segment.ms").value()).isEqualTo("3600000");
        }
    }

    @Test
    void aBadRequestSaysWhatIsWrong() {
        assertThat(api.admin()
                        .post("/v1/positions", Map.of("positions", List.of()))
                        .problem(400))
                .isEqualTo("invalid_request");
        assertThat(api.admin()
                        .post(
                                "/v1/positions",
                                Map.of(
                                        "positions",
                                        List.of(Map.of(
                                                "courierId",
                                                "P 5",
                                                "at",
                                                "2026-12-28T12:00:00Z",
                                                "latitude",
                                                0,
                                                "longitude",
                                                0))))
                        .body()
                        .toString())
                .contains("positions[0].courierId");
    }
}
