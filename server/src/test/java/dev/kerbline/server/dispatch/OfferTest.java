package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.Infrastructure;
import dev.kerbline.server.IntegrationTest;
import dev.kerbline.server.positions.Whereabouts;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Couriers who say no, say nothing, get lost or fall behind, and dispatchers who know better. */
@IntegrationTest
class OfferTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    Planner planner;

    @Autowired
    Keeper keeper;

    @Autowired
    Whereabouts whereabouts;

    @Autowired
    Infrastructure.TestClock clock;

    @BeforeEach
    void clear() {
        city.clear();
    }

    private static void later(String table, String column) {
        Infrastructure.superuser()
                .sql("update %s set %s = %s - interval '1 hour'".formatted(table, column, column))
                .update();
    }

    @Test
    void whoeverCancelsMaySayWhy() {
        String courier = city.courier(6, 46.048);
        long offered = city.place(2);
        planner.run();
        long waiting = city.place(2);
        for (String reason : new String[] {" The kitchen is closed ", "Something else"}) {
            for (long order : new long[] {offered, waiting}) {
                api.admin()
                        .post("/v1/orders/" + order + "/cancel", Map.of("reason", reason))
                        .expect(200);
            }
        }

        // The second one changed nothing, so it is not in the history.
        for (long order : new long[] {offered, waiting}) {
            JsonNode interventions = history(order).path("interventions");
            assertThat(interventions.size()).isEqualTo(1);
            assertThat(interventions.path(0).path("action").asString()).isEqualTo("CANCEL");
            assertThat(interventions.path(0).path("reason").asString()).isEqualTo("The kitchen is closed");
        }
        assertThat(history(offered)
                        .path("interventions")
                        .path(0)
                        .path("courierId")
                        .asString())
                .isEqualTo(courier);
        assertThat(history(waiting)
                        .path("interventions")
                        .path(0)
                        .path("courierId")
                        .isNull())
                .isTrue();

        long silent = city.place(2);
        api.admin()
                .post("/v1/orders/" + silent + "/cancel", Map.of("reason", " "))
                .expect(200);
        assertThat(history(silent).path("interventions").size()).isZero();
        assertThat(api.admin()
                        .post("/v1/orders/" + silent + "/cancel", Map.of("reason", "x".repeat(501)))
                        .status())
                .isEqualTo(400);
    }

    private JsonNode history(long order) {
        return api.admin().get("/v1/orders/" + order + "/history").expect(200).body();
    }

    private List<String> endings(long order) {
        List<String> endings = new ArrayList<>();
        history(order)
                .path("assignments")
                .forEach(each -> endings.add(each.path("courierId").asString() + " "
                        + each.path("ending").asString()));
        return endings;
    }

    @Test
    void whoRejectsIsNotAskedAgainSoSoon() {
        String near = city.courier(6, 46.049);
        String far = city.courier(6, 46.040);
        long order = city.place(2);
        planner.run();
        long offer = city.offer(near).path("id").asLong();
        assertThat(city.offer(near).path("orderIds").path(0).asLong()).isEqualTo(order);

        assertThat(city.answer(offer, "accept", far).problem(404)).isEqualTo("not_found");
        api.admin()
                .post("/v1/offers/" + offer + "/reject", Map.of("courierId", near, "note", "Flat tyre"))
                .expect(200);
        city.answer(offer, "reject", near).expect(200);
        assertThat(city.answer(offer, "accept", near).problem(409)).isEqualTo("offer_closed");
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
        assertThat(city.order(order).body().path("previous").path("courierId").asString())
                .isEqualTo(near);

        planner.run();
        assertThat(city.order(order).text("courierId")).isEqualTo(far);
        city.acceptAll();
        assertThat(endings(order)).containsExactly(far + " ", near + " REJECTED");
        assertThat(history(order).path("assignments").path(1).path("note").asString())
                .isEqualTo("Flat tyre");

        // After a while they are asked again.
        api.admin()
                .post("/v1/orders/" + order + "/give-back", Map.of("courierId", far))
                .expect(200);
        planner.run();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
        later("assignment", "ended_at");
        planner.run();
        assertThat(city.order(order).text("courierId")).isEqualTo(near);
    }

    @Test
    void whoDoesNotAnswerLosesTheOffer() {
        String courier = city.courier(6, 46.049);
        long order = city.place(2);
        planner.run();
        long offer = city.offer(courier).path("id").asLong();
        keeper.expire();
        assertThat(city.order(order).text("state")).isEqualTo("OFFERED");
        // Nobody is asked a second question before the first is answered.
        city.place(1);
        assertThat(planner.run()).isEqualTo(new Planner.Round(0, 0));

        Infrastructure.superuser()
                .sql(
                        "update offer set made_at = now() - interval '2 minutes', expires_at = now() - interval '1 second'")
                .update();
        assertThat(city.answer(offer, "accept", courier).problem(409)).isEqualTo("offer_closed");
        keeper.expire();
        keeper.expire();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
        assertThat(endings(order)).containsExactly(courier + " EXPIRED");
        assertThat(city.offer(courier).isNull()).isTrue();
    }

    @Test
    void anOfferEndsWithItsLastOrder() {
        String courier = city.courier(6, 46.049);
        long first = city.place(2);
        planner.run();
        long offer = city.offer(courier).path("id").asLong();
        api.admin().post("/v1/orders/" + first + "/cancel", null).expect(200);
        assertThat(api.admin().get("/v1/offers/" + offer).text("answer")).isEqualTo("WITHDRAWN");
        assertThat(city.offer(courier).isNull()).isTrue();
    }

    @Test
    void theHistorySaysWhoWasComparedAndWhy() {
        String near = city.courier(6, 46.049);
        String far = city.courier(6, 46.030);
        String small = city.courier(1, 46.049);
        long order = city.place(2);
        planner.run();

        JsonNode candidates = history(order).path("assignments").path(0).path("candidates");
        assertThat(candidates.values())
                .extracting(each -> each.path("courierId").asString())
                .containsExactly(near, far, small);
        assertThat(candidates.path(0).path("chosen").asBoolean()).isTrue();
        double chosen = candidates.path(0).path("cost").path("total").asDouble();
        assertThat(candidates.path(1).path("cost").path("total").asDouble()).isGreaterThan(chosen);
        assertThat(candidates.path(2).path("obstacle").asString()).isEqualTo("TOO_BIG");
        assertThat(history(order).path("assignments").path(0).path("madeBy").asString())
                .isEqualTo("matching");
    }

    @Test
    void aDispatcherKnowsBetter() {
        String near = city.courier(6, 46.049);
        String far = city.courier(6, 46.030);
        long order = city.place(2);
        planner.run();

        JsonNode choice = api.admin()
                .get("/v1/orders/" + order + "/candidates")
                .expect(200)
                .body()
                .path("items");
        assertThat(choice.values())
                .extracting(each -> each.path("courierId").asString())
                .containsExactly(near, far);
        long version = choice.path(1).path("version").asLong();
        Map<String, Object> assign =
                Map.of("courierId", far, "version", version, "pin", true, "reason", "Waits at the door already");
        assertThat(api.admin()
                        .post("/v1/orders/" + order + "/assign", Map.of("courierId", far, "pin", false))
                        .problem(400))
                .isEqualTo("invalid_request");
        JsonNode given = api.admin()
                .post("/v1/orders/" + order + "/assign", assign)
                .expect(200)
                .body();
        assertThat(given.path("state").asString()).isEqualTo("ASSIGNED");
        assertThat(given.path("courierId").asString()).isEqualTo(far);
        assertThat(given.path("pinned").asBoolean()).isTrue();
        assertThat(city.offer(near).isNull()).isTrue();
        // The plan of the courier is another one now.
        assertThat(api.admin().post("/v1/orders/" + order + "/assign", assign).problem(409))
                .isEqualTo("changed");

        JsonNode interventions = history(order).path("interventions");
        assertThat(interventions.values())
                .extracting(each -> each.path("action").asString())
                .containsExactly("PIN", "ASSIGN");
        assertThat(interventions.path(1).path("reason").asString()).isEqualTo("Waits at the door already");

        for (String what : new String[] {"unpin", "pin", "unassign"}) {
            assertThat(api.admin()
                            .post("/v1/orders/" + order + "/" + what, Map.of("courierId", near, "reason", "Not theirs"))
                            .problem(409))
                    .as("the dispatcher means somebody else")
                    .isEqualTo("changed");
        }
        assertThat(city.order(order).text("courierId")).isEqualTo(far);
        api.admin()
                .post("/v1/orders/" + order + "/unpin", Map.of("courierId", far, "reason", "No need"))
                .expect(200);
        api.admin()
                .post("/v1/orders/" + order + "/unassign", Map.of("reason", "Their mistake"))
                .expect(200);
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
        assertThat(api.admin()
                        .post("/v1/orders/" + order + "/unassign", Map.of("reason", "Again"))
                        .problem(409))
                .isEqualTo("wrong_state");
        planner.run();
        assertThat(city.order(order).text("state")).as("not to the same ones").isEqualTo("PLACED");
        String third = city.courier(6, 46.030);
        planner.run();
        assertThat(city.order(order).text("courierId")).isEqualTo(third);
    }

    @Test
    void nobodyCanInsistOnWhatIsImpossible() {
        String small = city.courier(1, 46.049);
        long order = city.place(2);
        assertThat(api.admin()
                        .post(
                                "/v1/orders/" + order + "/assign",
                                Map.of("courierId", small, "pin", false, "reason", "Try"))
                        .problem(409))
                .isEqualTo("does_not_fit");
        api.admin().post("/v1/couriers/" + small + "/end-shift", null).expect(200);
        assertThat(api.admin()
                        .post(
                                "/v1/orders/" + order + "/assign",
                                Map.of("courierId", small, "pin", false, "reason", "Try"))
                        .problem(409))
                .isEqualTo("off_duty");
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
    }

    /** Time goes by, and only some couriers send where they are. */
    private void later(Duration time, String... heard) {
        clock.forward(time);
        for (String courier : heard) {
            city.see(courier, 46.049);
        }
        Instant now = clock.instant().minusSeconds(5);
        await().until(() -> whereabouts.isCurrent()
                && Stream.of(heard)
                        .allMatch(courier ->
                                whereabouts.lastOf(courier).orElseThrow().at().isAfter(now)));
    }

    @Test
    void whoIsLostLosesWhatIsNotOnBoardAndNotPinned() {
        String lost = city.courier(6, 46.049);
        long onBoard = city.place(1);
        planner.run();
        city.acceptAll();
        city.report(onBoard, "picked-up", lost).expect(200);
        long pinned = city.place(1);
        planner.run();
        city.acceptAll();
        api.admin()
                .post("/v1/orders/" + pinned + "/pin", Map.of("reason", "Regular customer"))
                .expect(200);
        long waiting = city.place(1);
        planner.run();
        String other = city.courier(6, 46.040);
        String third = city.courier(6, 46.040);

        later(Duration.ofSeconds(100), other, third);
        keeper.leaveTheLost();
        assertThat(city.order(waiting).text("courierId")).as("not lost yet").isEqualTo(lost);
        later(Duration.ofSeconds(100), other, third);
        keeper.leaveTheLost();
        assertThat(city.order(waiting).text("state")).isEqualTo("PLACED");
        assertThat(endings(waiting)).containsExactly(lost + " COURIER_LOST");
        assertThat(city.order(onBoard).text("courierId")).isEqualTo(lost);
        assertThat(city.order(pinned).text("courierId")).isEqualTo(lost);
        planner.run();
        String next = Objects.requireNonNull(city.order(waiting).text("courierId"));
        assertThat(next).isIn(other, third);

        // If most of them are silent, it is not their fault.
        later(Duration.ofSeconds(200), next.equals(other) ? third : other);
        keeper.leaveTheLost();
        assertThat(city.order(waiting).text("courierId")).isEqualTo(next);
    }

    @Test
    void theOnlyCourierKeepsTheOrdersWithoutASignal() {
        String only = city.courier(6, 46.049);
        long order = city.place(1);
        planner.run();
        city.acceptAll();
        later(Duration.ofSeconds(200));
        keeper.leaveTheLost();
        assertThat(city.order(order).text("courierId")).isEqualTo(only);
    }

    @Test
    void whoForgetsToEndTheShiftKeepsOnlyWhatIsOnBoard() {
        String courier = city.courier(6, 46.049);
        long onBoard = city.place(1);
        planner.run();
        city.acceptAll();
        city.report(onBoard, "picked-up", courier).expect(200);
        long waiting = city.place(1);
        planner.run();
        city.acceptAll();
        api.admin()
                .post("/v1/orders/" + waiting + "/pin", Map.of("reason", "Regular customer"))
                .expect(200);

        endedAgo("1 minute");
        keeper.endForgottenShifts();
        assertThat(city.order(waiting).text("courierId"))
                .as("perhaps on the way")
                .isEqualTo(courier);
        endedAgo("4 minutes");
        keeper.endForgottenShifts();
        assertThat(endings(waiting)).containsExactly(courier + " SHIFT_ENDED");
        assertThat(city.order(waiting).text("state")).isEqualTo("PLACED");
        assertThat(city.order(onBoard).text("courierId")).isEqualTo(courier);
        city.report(onBoard, "delivered", courier).expect(200);
    }

    private static void endedAgo(String time) {
        Infrastructure.superuser()
                .sql("update courier set shift_ends_at = now() - interval '%s'".formatted(time))
                .update();
    }

    @Test
    void whoFallsBehindGetsHelp() {
        String slow = city.courier(6, 46.049);
        long order = city.place(1);
        planner.run();
        city.acceptAll();
        keeper.helpThoseBehind();
        assertThat(city.order(order).text("courierId")).isEqualTo(slow);

        String helper = city.courier(6, 46.049);
        clock.forward(Duration.ofSeconds(10));
        city.see(helper, 46.049);
        // Far outside of the city. Nobody believes that until it is said three times.
        for (int i = 3; i > 0; i--) {
            city.see(slow, 46.75, clock.instant().minusSeconds(i));
        }
        await().until(() -> whereabouts.placeOf(slow).orElseThrow().latitude() > 46.7);
        keeper.helpThoseBehind();
        assertThat(endings(order)).containsExactly(slow + " FELL_BEHIND");
        planner.run();
        assertThat(city.order(order).text("courierId")).isEqualTo(helper);
    }
}
