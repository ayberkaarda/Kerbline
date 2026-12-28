package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.IntegrationTest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class EstimateTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    Planner planner;

    @BeforeEach
    void clear() {
        city.clear();
    }

    private JsonNode estimate(long order) {
        return api.admin().get("/v1/orders/" + order + "/estimate").expect(200).body();
    }

    private static Instant instant(JsonNode node) {
        return Instant.parse(node.asString());
    }

    @Test
    void theRecipientKnowsWhenSomebodyComes() {
        long order = city.place(2);
        assertThat(estimate(order).path("deliveryAt").isNull()).isTrue();

        String courier = city.courier(6, 46.045);
        planner.run();
        city.acceptAll();
        JsonNode planned = estimate(order);
        Instant pickup = instant(planned.path("pickupAt"));
        // From the pickup it is more than a kilometer, after two minutes at the shop.
        assertThat(pickup)
                .isBetween(Instant.now().plusSeconds(60), Instant.now().plusSeconds(900));
        assertThat(instant(planned.path("deliveryAt"))).isBetween(pickup.plusSeconds(240), pickup.plusSeconds(1200));
        assertThat(planned.path("isLate").asBoolean()).isFalse();
        assertThat(instant(planned.path("seenAt"))).isBefore(Instant.now());

        city.report(order, "picked-up", courier).expect(200);
        assertThat(instant(estimate(order).path("pickupAt"))).isBefore(Instant.now());
        city.report(order, "delivered", courier).expect(200);
        assertThat(instant(estimate(order).path("deliveryAt"))).isBefore(Instant.now());
        assertThat(api.admin().get("/v1/orders/1/estimate").problem(404)).isEqualTo("not_found");
    }

    @Test
    void theWayFollowsTheStreets() {
        String courier = city.courier(6, 46.045);
        assertThat(path(courier).path("legs").values()).isEmpty();
        city.place(2);
        planner.run();
        city.acceptAll();

        JsonNode path = path(courier);
        assertThat(path.path("source").asString()).contains("OpenStreetMap");
        assertThat(path.path("legs").values()).hasSize(2).allSatisfy(leg -> {
            assertThat(leg.path("isOnRoads").asBoolean()).isTrue();
            assertThat(leg.path("line").size()).isGreaterThan(5);
            assertThat(leg.path("meters").asInt()).isBetween(500, 4000);
        });
        assertThat(path.path("legs").path(0).path("kind").asString()).isEqualTo("PICKUP");
    }

    private JsonNode path(String courier) {
        return api.admin().get("/v1/couriers/" + courier + "/path").expect(200).body();
    }
}
