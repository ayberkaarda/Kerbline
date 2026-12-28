package dev.kerbline.server.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.Infrastructure;
import dev.kerbline.server.IntegrationTest;
import dev.kerbline.server.dispatch.TestRounds;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class LiveTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    TestRounds rounds;

    @Autowired
    JsonMapper json;

    @Autowired
    Infrastructure.TestClock clock;

    @LocalServerPort
    int port;

    @BeforeEach
    void clear() {
        city.clear();
    }

    /** An open stream and what came out of it. */
    private final class Events implements AutoCloseable {

        private final HttpClient client = HttpClient.newHttpClient();
        private final List<JsonNode> data = new CopyOnWriteArrayList<>();
        private final List<String> names = new CopyOnWriteArrayList<>();
        private volatile boolean isOver;

        Events(String path, @Nullable String key) throws IOException, InterruptedException {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            if (key != null) {
                request.header("Authorization", "Bearer " + key);
            }
            HttpResponse<Stream<String>> response = client.send(request.build(), HttpResponse.BodyHandlers.ofLines());
            assertThat(response.statusCode()).isEqualTo(200);
            Thread.startVirtualThread(() -> {
                response.body().forEach(this::read);
                isOver = true;
            });
        }

        private void read(String line) {
            if (line.startsWith("event:")) {
                names.add(line.substring(6));
            } else if (line.startsWith("data:")) {
                data.add(json.readTree(line.substring(5)));
            }
        }

        /** Whether a message has this part. */
        boolean has(String list, String field, String value) {
            return data.stream()
                    .flatMap(each -> each.path(list).values().stream())
                    .anyMatch(each -> each.path(field).asString().equals(value));
        }

        JsonNode last() {
            return data.getLast();
        }

        @Override
        public void close() {
            client.shutdownNow();
        }
    }

    @Test
    void dispatchersSeeEveryChange() throws Exception {
        try (Events live = new Events("/v1/live", Infrastructure.ADMIN_KEY)) {
            await().until(() -> live.names.contains("ready"));
            String courier = city.courier(6, 46.049);
            long order = city.place(2);
            await().until(() -> live.has("orders", "state", "PLACED") && live.has("couriers", "id", courier));
            rounds.plan();
            await().until(() -> live.has("orders", "state", "OFFERED"));
            city.acceptAll();
            await().until(() -> live.has("orders", "state", "ASSIGNED"));
            assertThat(live.has("orders", "pinned", "true")).isFalse();
            api.admin()
                    .post("/v1/orders/" + order + "/pin", Map.of("reason", "Regular customer"))
                    .expect(200);
            await().until(() -> live.has("orders", "pinned", "true"));

            JsonNode board = api.admin().get("/v1/board").expect(200).body();
            assertThat(board.path("orders").path(0).path("id").asLong()).isEqualTo(order);
            JsonNode stops = board.path("couriers").path(0).path("stops");
            assertThat(stops.path(0).path("name").asString()).isEqualTo("Copper Ladle");
            assertThat(stops.path(1).path("dueUntil").isNull()).isFalse();
            assertThat(board.path("mapSource").asString()).contains("OpenStreetMap");
        }
    }

    @Test
    void aRecipientSeesTheCourierOnlyWhileTheOrderIsOnTheWay() throws Exception {
        String courier = city.courier(6, 46.049);
        long order = city.place(2);
        String token = api.with("SHOP")
                .get("/v1/orders/" + order + "/tracking")
                .expect(200)
                .text("token");
        try (Events live = new Events("/v1/tracking/" + token + "/live", null)) {
            await().until(() -> !live.data.isEmpty());
            assertThat(live.last().path("state").asString()).isEqualTo("PLACED");
            rounds.plan();
            assertThat(api.anybody().get("/v1/tracking/" + token).text("state"))
                    .as("that somebody is being asked is nobody's business")
                    .isEqualTo("PLACED");
            city.acceptAll();
            await().until(() -> live.last().path("state").asString().equals("ASSIGNED"));
            assertThat(live.last().path("arrivesAt").isNull()).isFalse();
            assertThat(live.last().path("courier").isNull()).isTrue();

            city.report(order, "picked-up", courier).expect(200);
            assertThat(api.anybody()
                            .get("/v1/tracking/" + token)
                            .body()
                            .path("courier")
                            .isNull())
                    .as("the last place is from before the pickup")
                    .isTrue();
            await().until(() -> {
                city.see(courier, 46.0491);
                return !live.last().path("courier").isNull();
            });
            double before = live.last().path("courier").path("latitude").asDouble();
            city.see(courier, 46.0492);
            await().until(() -> live.last().path("courier").path("latitude").asDouble() != before);

            city.report(order, "delivered", courier).expect(200);
            await().until(() -> live.last().path("state").asString().equals("DELIVERED"));
            assertThat(live.last().path("courier").isNull()).isTrue();
            assertThat(live.last().toString()).doesNotContain(courier).doesNotContain("Cinder Row");
            clock.forward(Duration.ofHours(3));
            await().until(() -> live.isOver);
        }
        assertThat(api.anybody().get("/v1/tracking/" + token).problem(410)).isEqualTo("over");
    }

    @Test
    void aStreamEndsWithItsKey() throws Exception {
        JsonNode key = api.admin()
                .post("/v1/keys", Map.of("name", "for a day", "role", "READER"))
                .expect(201)
                .body();
        try (Events admin = new Events("/v1/live", Infrastructure.ADMIN_KEY);
                Events live = new Events("/v1/live", key.path("secret").asString())) {
            await().until(() -> live.names.contains("ready"));
            api.admin()
                    .send(HttpMethod.DELETE, "/v1/keys/" + key.path("id").asString(), null)
                    .expect(204);
            await().until(() -> live.isOver);
            assertThat(admin.isOver).isFalse();
        }
    }

    @Test
    void nobodyCanGuessALink() {
        long order = city.place(2);
        String token = api.admin().get("/v1/orders/" + order + "/tracking").text("token");
        long neighbour = city.place(2);
        for (String wrong : new String[] {
            token.replace(Long.toString(order), Long.toString(neighbour)),
            token.substring(0, token.length() - 1),
            Long.toString(order),
            "x",
            "99999999999999999999." + token.substring(token.indexOf('.') + 1)
        }) {
            assertThat(api.anybody().get("/v1/tracking/" + wrong).problem(404)).isEqualTo("not_found");
        }
        assertThat(api.anybody().get("/v1/live").problem(401)).isEqualTo("unauthenticated");
        assertThat(api.with("SHOP").get("/v1/live").problem(403)).isEqualTo("forbidden");
    }
}
