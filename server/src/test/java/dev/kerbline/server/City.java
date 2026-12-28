package dev.kerbline.server;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Couriers and orders for tests. */
@TestComponent
public class City {

    private static final AtomicLong NEXT = new AtomicLong();

    private final Api api;
    private final Infrastructure.TestClock clock;

    City(Api api, Infrastructure.TestClock clock) {
        this.api = api;
        this.clock = clock;
    }

    /** Everything that happened before is over. */
    public void clear() {
        JdbcClient database = Infrastructure.superuser();
        database.sql("truncate intervention, route_stop, assignment, offer, delivery_order, courier, zone, instance")
                .update();
        clock.reset();
    }

    /** An order that can be sent. */
    static Map<String, Object> order(int size, Duration promise) {
        return order(size, promise, 46.050);
    }

    private static Map<String, Object> order(int size, Duration promise, double latitude) {
        Instant now = Instant.now();
        return new HashMap<>(Map.of(
                "reference", "R-" + NEXT.incrementAndGet(),
                "pickup", Map.of("name", "Copper Ladle", "latitude", latitude, "longitude", 14.500),
                "dropoff", Map.of("name", "9 Cinder Row", "latitude", 46.060, "longitude", 14.500),
                "size", size,
                "readyAt", now.toString(),
                "dueFrom", now.toString(),
                "dueUntil", now.plus(promise).toString()));
    }

    public long place(int size) {
        return place(size, 46.050);
    }

    /** An order of a shop that is somewhere else. */
    public long place(int size, double latitude) {
        return api.admin()
                .post("/v1/orders", order(size, Duration.ofMinutes(90), latitude))
                .expect(201)
                .body()
                .path("id")
                .asLong();
    }

    /** A courier on duty who is somewhere, as all instances know. */
    public String courier(int capacity, double latitude) {
        String id = "K-" + NEXT.incrementAndGet();
        api.admin()
                .post("/v1/couriers", Map.of("id", id, "vehicle", "SCOOTER", "capacity", capacity))
                .expect(201);
        startShift(id);
        see(id, latitude);
        await().until(() ->
                !api.admin().get("/v1/couriers/" + id).body().path("position").isNull());
        return id;
    }

    public void startShift(String courier) {
        api.admin()
                .post(
                        "/v1/couriers/" + courier + "/start-shift",
                        Map.of("endsAt", Instant.now().plus(Duration.ofHours(4)).toString()))
                .expect(200);
    }

    public void see(String courier, double latitude) {
        see(courier, latitude, clock.instant());
    }

    public void see(String courier, double latitude, Instant at) {
        api.admin()
                .post(
                        "/v1/positions",
                        Map.of(
                                "positions",
                                List.of(Map.of(
                                        "courierId",
                                        courier,
                                        "at",
                                        at.toString(),
                                        "latitude",
                                        latitude,
                                        "longitude",
                                        14.5))))
                .expect(202);
    }

    /** The question that a courier has not answered. */
    public JsonNode offer(String courier) {
        return api.admin().get("/v1/couriers/" + courier).expect(200).body().path("offer");
    }

    public Api.Response answer(long offer, String what, String courier) {
        return api.admin().post("/v1/offers/%d/%s".formatted(offer, what), Map.of("courierId", courier));
    }

    /** Everybody says yes to everything. */
    public void acceptAll() {
        for (JsonNode courier :
                api.admin().get("/v1/couriers").body().path("items").values()) {
            if (!courier.path("offer").isNull()) {
                answer(
                                courier.path("offer").path("id").asLong(),
                                "accept",
                                courier.path("id").asString())
                        .expect(200);
            }
        }
    }

    public Api.Response report(long order, String what, String courier) {
        return api.admin().post("/v1/orders/%d/%s".formatted(order, what), Map.of("courierId", courier));
    }

    public Api.Response order(long id) {
        return api.admin().get("/v1/orders/" + id).expect(200);
    }
}
