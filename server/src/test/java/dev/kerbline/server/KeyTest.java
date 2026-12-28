package dev.kerbline.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class KeyTest {

    @Autowired
    Api api;

    @Test
    void nobodyGetsInWithoutAKey() {
        assertThat(api.anybody().get("/v1/orders").problem(401)).isEqualTo("unauthenticated");
        assertThat(api.anybody().get("/v1/anything").problem(401)).isEqualTo("unauthenticated");
    }

    /** What a role may not do is refused before anybody looks at the request. */
    @ParameterizedTest
    @CsvSource({
        "READER,     true,  false, false, false, false",
        "SHOP,       false, true,  false, false, false",
        "GATEWAY,    false, false, true,  false, false",
        "DISPATCHER, true,  true,  true,  true,  false",
        "ADMIN,      true,  true,  true,  true,  true",
    })
    void eachRoleHasItsRequests(
            String role, boolean read, boolean order, boolean report, boolean dispatch, boolean keys) {
        Api.Client client = api.with(role);
        assertThat(client.get("/v1/me").expect(200).text("role")).isEqualTo(role);
        assertThat(client.get("/v1/orders").status() != 403).isEqualTo(read);
        assertThat(client.get("/v1/couriers").status() != 403).isEqualTo(read);
        assertThat(client.get("/v1/orders/1").status() != 403).isEqualTo(read || order);
        assertThat(client.get("/v1/couriers/nobody").status() != 403).isEqualTo(read || report);
        for (String path : new String[] {"/v1/orders", "/v1/orders/1/cancel"}) {
            assertThat(client.post(path, Map.of()).status() != 403).isEqualTo(order);
        }
        for (String path : new String[] {
            "/v1/positions",
            "/v1/orders/1/picked-up",
            "/v1/orders/1/delivered",
            "/v1/orders/1/give-back",
            "/v1/offers/1/accept",
            "/v1/offers/1/reject",
            "/v1/couriers/nobody/start-shift",
            "/v1/couriers/nobody/end-shift"
        }) {
            assertThat(client.post(path, Map.of()).status() != 403).as(path).isEqualTo(report);
        }
        for (String path : new String[] {
            "/v1/couriers", "/v1/orders/1/assign", "/v1/orders/1/unassign", "/v1/orders/1/pin", "/v1/orders/1/unpin"
        }) {
            assertThat(client.post(path, Map.of()).status() != 403).as(path).isEqualTo(dispatch);
        }
        for (String path : new String[] {"/v1/board", "/v1/orders/1/history", "/v1/orders/1/candidates"}) {
            assertThat(client.get(path).status() != 403).as(path).isEqualTo(read);
        }
        assertThat(client.get("/v1/keys").status() != 403).isEqualTo(keys);
    }

    @Test
    void aShopCanPlaceAnOrderAndTakeItBack() {
        Api.Client shop = api.with("SHOP");
        long id = shop.post("/v1/orders", City.order(1, Duration.ofMinutes(30)))
                .expect(201)
                .body()
                .path("id")
                .asLong();
        assertThat(shop.post("/v1/orders/" + id + "/cancel", null).expect(200).text("state"))
                .isEqualTo("CANCELLED");
    }

    @Test
    void aRevokedKeyIsUselessAtOnce() {
        JsonNode created = api.admin()
                .post("/v1/keys", Map.of("name", "for a day", "role", "READER"))
                .expect(201)
                .body();
        String id = created.path("id").asString();
        Api.Client holder = api.holding(created.path("secret").asString());
        holder.get("/v1/orders").expect(200);
        api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).expect(204);
        assertThat(holder.get("/v1/orders").problem(401)).isEqualTo("unauthenticated");
        assertThat(api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).problem(404))
                .isEqualTo("not_found");
    }

    @Test
    void theLastAdminStays() {
        String id = api.admin().get("/v1/me").text("keyId");
        for (JsonNode key : api.admin().get("/v1/keys").body().path("items").values()) {
            if (key.path("role").asString().equals("ADMIN")
                    && !key.path("id").asString().equals(id)) {
                api.admin()
                        .send(HttpMethod.DELETE, "/v1/keys/" + key.path("id").asString(), null)
                        .expect(204);
            }
        }
        assertThat(api.admin().send(HttpMethod.DELETE, "/v1/keys/" + id, null).problem(409))
                .isEqualTo("last_admin_key");
    }
}
