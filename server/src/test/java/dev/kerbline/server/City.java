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

/** Couriers and orders for tests. */
@TestComponent
public class City {

    private static final AtomicLong NEXT = new AtomicLong();

    private final Api api;

    City(Api api) {
        this.api = api;
    }

    /** Everything that happened before is over. */
    public void clear() {
        JdbcClient database = Infrastructure.superuser();
        database.sql("truncate route_stop, assignment, delivery_order, courier").update();
    }

    /** An order that can be sent. */
    static Map<String, Object> order(int size, Duration promise) {
        Instant now = Instant.now();
        return new HashMap<>(Map.of(
                "reference", "R-" + NEXT.incrementAndGet(),
                "pickup", Map.of("name", "Copper Ladle", "latitude", 46.050, "longitude", 14.500),
                "dropoff", Map.of("name", "9 Cinder Row", "latitude", 46.060, "longitude", 14.500),
                "size", size,
                "readyAt", now.toString(),
                "dueFrom", now.toString(),
                "dueUntil", now.plus(promise).toString()));
    }

    public long place(int size) {
        return api.admin()
                .post("/v1/orders", order(size, Duration.ofMinutes(90)))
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
        see(courier, latitude, Instant.now());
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

    public Api.Response report(long order, String what, String courier) {
        return api.admin().post("/v1/orders/%d/%s".formatted(order, what), Map.of("courierId", courier));
    }

    public Api.Response order(long id) {
        return api.admin().get("/v1/orders/" + id).expect(200);
    }
}
