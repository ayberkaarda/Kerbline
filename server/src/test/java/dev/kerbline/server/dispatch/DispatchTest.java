package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.kerbline.domain.Route;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Budget;
import dev.kerbline.planning.Plan;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.planning.Strategy;
import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.Infrastructure;
import dev.kerbline.server.IntegrationTest;
import dev.kerbline.server.zones.Leases;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class DispatchTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    Leases leases;

    @Autowired
    Planner planner;

    @Autowired
    SnapshotReader snapshots;

    @Autowired
    Strategy strategy;

    @Autowired
    TravelTimes travel;

    @Autowired
    DispatchService dispatch;

    @Autowired
    PlanningSettings settings;

    @Autowired
    Infrastructure.TestClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @BeforeEach
    void clear() {
        city.clear();
    }

    private void plan() {
        planner.run();
        city.acceptAll();
    }

    private JsonNode courier(String id) {
        return api.admin().get("/v1/couriers/" + id).expect(200).body();
    }

    @Test
    void anOrderGoesFromTheShopToTheRecipient() {
        String far = city.courier(6, 46.030);
        String near = city.courier(6, 46.048);
        long order = city.place(4);

        assertThat(planner.run()).isEqualTo(new Planner.Round(1, 1));
        assertThat(city.order(order).text("courierId")).isEqualTo(near);
        assertThat(city.order(order).text("state")).isEqualTo("OFFERED");
        assertThat(city.report(order, "picked-up", near).problem(409)).isEqualTo("wrong_state");
        city.acceptAll();
        assertThat(city.order(order).text("state")).isEqualTo("ASSIGNED");
        assertThat(courier(near).path("stops").values())
                .extracting(stop ->
                        stop.path("kind").asString() + stop.path("loadAfter").asInt())
                .containsExactly("PICKUP4", "DROPOFF0");
        assertThat(courier(far).path("stops").values()).isEmpty();
        assertThat(planner.run()).isEqualTo(new Planner.Round(0, 0));

        assertThat(city.report(order, "delivered", near).problem(409)).isEqualTo("wrong_state");
        assertThat(city.report(order, "picked-up", far).problem(409)).isEqualTo("not_yours");
        for (int i = 0; i < 2; i++) {
            assertThat(city.report(order, "picked-up", near).expect(200).text("state"))
                    .isEqualTo("PICKED_UP");
        }
        assertThat(courier(near).path("onBoard").asInt()).isEqualTo(4);
        assertThat(api.admin().post("/v1/orders/" + order + "/cancel", null).problem(409))
                .isEqualTo("wrong_state");
        for (int i = 0; i < 2; i++) {
            assertThat(city.report(order, "delivered", near).expect(200).text("state"))
                    .isEqualTo("DELIVERED");
        }
        assertThat(city.order(order).text("courierId")).isEqualTo(near);
        assertThat(courier(near).path("stops").values()).isEmpty();
    }

    @Test
    void aCancelledOrderLeavesTheRoute() {
        String courier = city.courier(6, 46.048);
        long kept = city.place(2);
        long cancelled = city.place(2);
        plan();
        api.admin().post("/v1/orders/" + cancelled + "/cancel", null).expect(200);
        api.admin().post("/v1/orders/" + cancelled + "/cancel", null).expect(200);

        assertThat(city.order(cancelled).body().path("courierId").isNull()).isTrue();
        assertThat(courier(courier).path("stops").values())
                .extracting(stop -> stop.path("orderId").asLong())
                .containsExactly(kept, kept);
    }

    @Test
    void whatIsNotOnBoardGoesBackWhenTheShiftEnds() {
        String courier = city.courier(6, 46.048);
        long onBoard = city.place(2);
        plan();
        city.report(onBoard, "picked-up", courier).expect(200);
        assertThat(api.admin()
                        .post("/v1/couriers/" + courier + "/end-shift", null)
                        .problem(409))
                .isEqualTo("orders_on_board");
        city.report(onBoard, "delivered", courier).expect(200);

        long waiting = city.place(2);
        plan();
        JsonNode after = api.admin()
                .post("/v1/couriers/" + courier + "/end-shift", null)
                .expect(200)
                .body();
        assertThat(after.path("onDuty").asBoolean()).isFalse();
        assertThat(city.order(waiting).text("state")).isEqualTo("PLACED");
        plan();
        assertThat(city.order(waiting).text("state")).isEqualTo("PLACED");
        city.startShift(courier);
        plan();
        assertThat(city.order(waiting).text("courierId")).isEqualTo(courier);
    }

    @Test
    void onlyWhatHasChangedMeanwhileIsNotStored() {
        String first = city.courier(4, 46.048);
        String second = city.courier(4, 46.047);
        for (int i = 0; i < 4; i++) {
            city.place(4);
        }
        Leases.Held held = leases.renew();
        Snapshot snapshot = snapshots.read(held.zones());
        Plan plan = strategy.plan(snapshot, travel, Budget.of(1, 100));
        assertThat(plan.routes()).hasSizeGreaterThan(0);

        // The first courier goes home, and somebody takes one order back.
        Plan.NewRoute ofFirst = route(plan, first);
        Plan.NewRoute twoOrders = new Plan.NewRoute(
                second,
                snapshot.couriers().stream()
                        .filter(courier -> courier.id().equals(second))
                        .findFirst()
                        .orElseThrow()
                        .version(),
                snapshot.orders().stream()
                        .limit(2)
                        .map(open -> open.order().id())
                        .toList(),
                Route.empty(4)
                        .with(snapshot.orders().get(0).order())
                        .with(snapshot.orders().get(1).order()),
                ofFirst.timetable());
        api.admin().post("/v1/couriers/" + first + "/end-shift", null).expect(200);
        long takenBack = twoOrders.orders().getFirst();
        api.admin().post("/v1/orders/" + takenBack + "/cancel", null).expect(200);

        assertThat(dispatch.offer(ofFirst, "test", Map.of(), held)).isEmpty();
        assertThat(dispatch.offer(twoOrders, "test", Map.of(), held))
                .containsExactly(twoOrders.orders().getLast());
        assertThat(courier(second).path("stops").values()).hasSize(2);
        assertThat(dispatch.offer(twoOrders, "test", Map.of(), held)).isEmpty();
    }

    private static Plan.NewRoute route(Plan plan, String courier) {
        return plan.routes().stream()
                .filter(route -> route.courierId().equals(courier))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void nobodyIsPlannedWithoutAFreshPlace() {
        String courier = city.courier(6, 46.048);
        long order = city.place(2);
        Infrastructure.superuser()
                .sql("update courier set shift_ends_at = now() - interval '1 second' where id = :id")
                .param("id", courier)
                .update();
        plan();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");

        String unseen = "K-unseen";
        api.admin()
                .post("/v1/couriers", Map.of("id", unseen, "vehicle", "CAR", "capacity", 12))
                .expect(201);
        city.startShift(unseen);
        plan();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");

        // Seen, but too long ago.
        city.courier(6, 46.048);
        clock.forward(Duration.ofSeconds(70));
        plan();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");
    }

    /** More of them than a round looks at, and all of them more urgent. */
    @Test
    void ordersThatNobodyCanBringDoNotKeepOthersOut() {
        city.courier(6, 46.048);
        int tooMany = settings.orders() + 20;
        Infrastructure.superuser().sql("""
                        insert into delivery_order (reference, pickup_name, pickup_latitude, pickup_longitude,
                            dropoff_name, dropoff_latitude, dropoff_longitude, size, ready_at, due_from, due_until)
                        select 'big-' || n, 'Shop', 46.05, 14.5, 'Door', 46.06, 14.5, 50, now(), now(),
                            now() + interval '1 hour' from generate_series(1, :count) n
                        """).param("count", tooMany).update();
        long order = city.place(1);
        await().until(() -> {
            plan();
            return !city.order(order).text("state").equals("PLACED");
        });
    }

    @Test
    void theSameReportAgainLeavesThePlanAsItIs() {
        String courier = city.courier(6, 46.048);
        long order = city.place(2);
        planner.run();
        long offer = city.offer(courier).path("id").asLong();
        for (Supplier<Api.Response> report : List.<Supplier<Api.Response>>of(
                () -> city.answer(offer, "accept", courier),
                () -> city.report(order, "picked-up", courier),
                () -> city.report(order, "delivered", courier))) {
            report.get().expect(200);
            long version = version(courier);
            report.get().expect(200);
            assertThat(version(courier)).isEqualTo(version);
        }
    }

    private long version(String courier) {
        return jdbc.sql("select version from courier where id = :id")
                .param("id", courier)
                .query(Long.class)
                .single();
    }

    /** These need more than one step, so nobody sees them before the end. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                // More on board than what fits, although every stop leaves less.
                """
                update delivery_order set state = 'PICKED_UP', picked_up_at = now();
                delete from route_stop where kind = 'PICKUP';
                update route_stop set seq = 1, load_after = 4 where order_id = (select min(id) from delivery_order);
                update route_stop set seq = 2, load_after = 0 where order_id = (select max(id) from delivery_order)
                """,
                // An order whose courier now has another one.
                """
                insert into delivery_order (reference, state, pickup_name, pickup_latitude, pickup_longitude,
                        dropoff_name, dropoff_latitude, dropoff_longitude, size, ready_at, due_from, due_until)
                    select 'copy', 'ASSIGNED', pickup_name, pickup_latitude, pickup_longitude, dropoff_name,
                        dropoff_latitude, dropoff_longitude, size, ready_at, due_from, due_until
                    from delivery_order order by id limit 1;
                update route_stop set order_id = (select max(id) from delivery_order)
                    where order_id = (select min(id) from delivery_order);
                update assignment set order_id = (select max(id) from delivery_order)
                    where order_id = (select min(id) from delivery_order)
                """
            })
    void theDatabaseLooksAtEverythingAtTheEnd(String changes) {
        city.courier(6, 46.048);
        for (int i = 0; i < 2; i++) {
            city.place(4);
            planner.run();
            city.acceptAll();
        }
        try (var connection = Infrastructure.superuserConnection()) {
            JdbcClient superuser = JdbcClient.create(connection);
            assertThatThrownBy(() -> new TransactionTemplate(new DataSourceTransactionManager(connection))
                            .executeWithoutResult(_ -> superuser.sql(changes).update()))
                    .rootCause()
                    .hasMessageMatching("(?s).*(on board, and they do not fit|does not fit its assignment).*");
        }
    }

    /** The database refuses these on its own, whoever writes them. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                // A second courier for an order.
                "insert into assignment (order_id, courier_id, made_by) select order_id, 'other', 'x' from assignment",
                // More than what fits.
                "update delivery_order set size = 7",
                "update route_stop set load_after = 7 where kind = 'PICKUP'",
                // A load that is not true.
                "update route_stop set load_after = 1 where kind = 'PICKUP'",
                // The drop-off before the pickup.
                "update route_stop set seq = 3 where kind = 'PICKUP'",
                // An order that the route forgets.
                "delete from route_stop",
                "delete from route_stop where kind = 'DROPOFF'",
                "delete from route_stop where kind = 'PICKUP'",
                // An order on the way of somebody else.
                "update route_stop set courier_id = 'other'",
                // An order without a courier, and a courier with an order that is over.
                "update delivery_order set state = 'PLACED'",
                "update delivery_order set state = 'CANCELLED', cancelled_at = now()",
                "update assignment set ended_at = now(), ending = 'CANCELLED'",
                // On board, but still to be fetched.
                "update delivery_order set state = 'PICKED_UP', picked_up_at = now()",
                // Offered, although the courier has said yes, and a question about nothing.
                "update delivery_order set state = 'OFFERED'",
                "update offer set closed_at = null, answer = null",
                "insert into offer (courier_id, expires_at) values ('other', now() + interval '1 minute')",
            })
    void theDatabaseKnowsWhatIsImpossible(String change) {
        city.courier(6, 46.048);
        api.admin()
                .post("/v1/couriers", Map.of("id", "other", "vehicle", "SCOOTER", "capacity", 6))
                .expect(201);
        city.place(4);
        assertThat(planner.run().offered()).isEqualTo(1);
        city.acceptAll();

        JdbcClient superuser = Infrastructure.superuser();
        assertThatThrownBy(() -> superuser.sql(change).update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theServiceCannotDeleteOrders() {
        city.place(1);
        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(
                                _ -> jdbc.sql("delete from delivery_order").update()))
                .hasMessageContaining("permission denied");
    }

    @Test
    void severalOrdersOfOneRoundGoToOneCourier() {
        String courier = city.courier(12, 46.048);
        List<Long> orders = List.of(city.place(3), city.place(3), city.place(3));
        assertThat(planner.run()).isEqualTo(new Planner.Round(3, 3));
        assertThat(orders)
                .allSatisfy(
                        order -> assertThat(city.order(order).text("courierId")).isEqualTo(courier));
    }
}
