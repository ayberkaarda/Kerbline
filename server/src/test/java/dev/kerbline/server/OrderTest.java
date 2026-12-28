package dev.kerbline.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class OrderTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @BeforeEach
    void clear() {
        city.clear();
    }

    @Test
    void theSameReferenceIsTheSameOrder() {
        Map<String, Object> order = City.order(2, Duration.ofMinutes(30));
        Api.Response first = api.admin().post("/v1/orders", order).expect(201);
        assertThat(first.text("state")).isEqualTo("PLACED");
        assertThat(api.admin().post("/v1/orders", order).expect(200).body()).isEqualTo(first.body());

        order.put("size", 3);
        assertThat(api.admin().post("/v1/orders", order).problem(409)).isEqualTo("reference_taken");
    }

    @Test
    void anImpossiblePromiseIsRefused() {
        Map<String, Object> order = City.order(2, Duration.ofMinutes(30));
        order.put("readyAt", Instant.now().plus(Duration.ofHours(1)).toString());
        assertThat(api.admin().post("/v1/orders", order).expect(400).body().toString())
                .contains("dueUntilPossible");

        // The database cannot tell these two apart.
        order = City.order(2, Duration.ofMinutes(30));
        Instant ready = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(600);
        order.put("readyAt", ready.plusNanos(100).toString());
        order.put("dueUntil", ready.plusNanos(101).toString());
        assertThat(api.admin().post("/v1/orders", order).problem(400)).isEqualTo("invalid_request");

        assertThat(api.admin()
                        .post("/v1/orders", past(City.order(2, Duration.ofMinutes(30))))
                        .problem(422))
                .isEqualTo("not_plannable");
        order = City.order(2, Duration.ofMinutes(30));
        order.put("pickup", Map.of("name", "Nowhere", "latitude", 91, "longitude", 0));
        assertThat(api.admin().post("/v1/orders", order).problem(400)).isEqualTo("invalid_request");
    }

    private static Map<String, Object> past(Map<String, Object> order) {
        Instant yesterday = Instant.now().minus(Duration.ofDays(1));
        order.put("readyAt", yesterday.toString());
        order.put("dueFrom", yesterday.toString());
        order.put("dueUntil", yesterday.plusSeconds(60).toString());
        return order;
    }

    @Test
    void theListHasPages() {
        long one = city.place(1);
        long two = city.place(1);
        long three = city.place(1);
        api.admin().post("/v1/orders/" + two + "/cancel", null).expect(200);

        Api.Response page = api.admin().get("/v1/orders?limit=2").expect(200);
        assertThat(page.body().path("items").values())
                .extracting(order -> order.path("id").asLong())
                .containsExactly(three, two);
        assertThat(api.admin()
                        .get("/v1/orders?limit=2&before=" + page.text("next"))
                        .body()
                        .path("items")
                        .values())
                .extracting(order -> order.path("id").asLong())
                .containsExactly(one);
        assertThat(api.admin()
                        .get("/v1/orders?state=CANCELLED")
                        .body()
                        .path("items")
                        .values())
                .hasSize(1);
        assertThat(api.admin().get("/v1/orders/1").problem(404)).isEqualTo("not_found");
    }
}
