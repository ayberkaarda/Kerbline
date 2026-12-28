package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.Infrastructure;
import dev.kerbline.server.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Several planners, couriers and a shop that changes its mind, all at once. */
@IntegrationTest
class RaceTest {

    private static final int COURIERS = 8;
    private static final int PLANNERS = 4;
    private static final int ORDERS = 120;

    /** In two zones, whose border is at 46.035. So two planners want the same couriers all the time. */
    private static final double[] SHOPS = {46.033, 46.037};

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    TestRounds rounds;

    @BeforeEach
    void clear() {
        city.clear();
    }

    @Test
    void noOrderHasTwoCouriersAndNobodyCarriesTooMuch() throws Exception {
        List<String> couriers = new ArrayList<>();
        for (int i = 0; i < COURIERS; i++) {
            couriers.add(city.courier(6, 46.03 + i * 0.002));
        }
        AtomicBoolean isOver = new AtomicBoolean();
        int cancelled = 0;
        List<Future<?>> work = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < PLANNERS; i++) {
                // Each one is another instance.
                Planner planner = rounds.anotherPlanner();
                work.add(threads.submit(until(isOver, planner::run)));
            }
            for (String courier : couriers) {
                work.add(threads.submit(until(isOver, () -> nextStop(courier))));
            }
            work.add(threads.submit(until(isOver, () -> {
                couriers.forEach(courier -> city.see(courier, 46.035));
                return null;
            })));
            Random random = new Random(7);
            for (int i = 0; i < ORDERS; i++) {
                long order = city.place(1 + random.nextInt(4), SHOPS[i % 2]);
                if (i % 4 == 0) {
                    int status = api.admin()
                            .post("/v1/orders/" + order + "/cancel", null)
                            .status();
                    assertThat(status).isIn(200, 409);
                    cancelled += status == 200 ? 1 : 0;
                }
            }
            Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
            while (open() > 0 && Instant.now().isBefore(deadline)) {
                Thread.onSpinWait();
            }
            isOver.set(true);
            for (Future<?> each : work) {
                each.get();
            }
        }

        JdbcClient database = Infrastructure.superuser();
        assertThat(open()).isZero();
        assertThat(database.sql("select count(*) from zone")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(database.sql("select count(*) from delivery_order where state = 'DELIVERED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(ORDERS - cancelled);
        // Looks at the whole history and not only at the end.
        assertThat(database.sql("""
                                select count(*) from assignment a join assignment b
                                on a.order_id = b.order_id and a.id < b.id
                                and tstzrange(a.made_at, a.ended_at) && tstzrange(b.made_at, b.ended_at)
                                """).query(Integer.class).single()).isZero();
        assertThat(database.sql("""
                                select coalesce(max(load), 0) from (
                                    select sum(e.change * o.size)
                                        over (partition by a.courier_id order by e.at, e.change) as load
                                    from assignment a join delivery_order o on o.id = a.order_id
                                    cross join lateral (values (o.picked_up_at, 1), (o.delivered_at, -1)) e (at, change)
                                    where a.ending = 'DELIVERED') loads
                                """).query(Integer.class).single()).isBetween(1, 6);
    }

    /** The courier does the first thing on the list. */
    private Object nextStop(String courier) {
        JsonNode now = api.admin().get("/v1/couriers/" + courier).expect(200).body();
        JsonNode offer = now.path("offer");
        if (!offer.isNull()) {
            // Every fifth one is not wanted. 409 if all its orders were taken back in this moment.
            String answer = offer.path("id").asLong() % 5 == 0 ? "reject" : "accept";
            assertThat(city.answer(offer.path("id").asLong(), answer, courier).status())
                    .isIn(200, 409);
            return offer;
        }
        JsonNode stop = now.path("stops").path(0);
        if (!stop.isMissingNode()) {
            String what = stop.path("kind").asString().equals("PICKUP") ? "picked-up" : "delivered";
            // 409 if the order was taken back in this moment.
            assertThat(city.report(stop.path("orderId").asLong(), what, courier).status())
                    .isIn(200, 409);
        }
        return stop;
    }

    private static int open() {
        return Infrastructure.superuser()
                .sql(
                        "select count(*) from delivery_order where state in ('PLACED', 'OFFERED', 'ASSIGNED', 'PICKED_UP')")
                .query(Integer.class)
                .single();
    }

    private static Callable<Void> until(AtomicBoolean isOver, Callable<?> step) {
        return () -> {
            while (!isOver.get()) {
                step.call();
            }
            return null;
        };
    }
}
