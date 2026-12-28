package dev.kerbline.planning;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.StraightLine;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** What has to be true of every plan, whoever made it. */
class StrategiesTest {

    private final StraightLine travel = new StraightLine();

    static List<Strategy> all() {
        return List.of(new NearestCourier(), new BatchedMatching(), new InsertionSearch());
    }

    @Provide
    Arbitrary<Strategy> strategies() {
        return Arbitraries.of(all());
    }

    @Property(tries = 600)
    void everyPlanCanBeRidden(
            @ForAll("strategies") Strategy strategy,
            @ForAll long seed,
            @ForAll @IntRange(max = 15) int orders,
            @ForAll @IntRange(max = 6) int couriers) {
        Snapshot snapshot = Worlds.world(seed, orders, couriers);
        Plan plan = strategy.plan(snapshot, travel, Budget.of(seed, 40));

        Map<Long, OpenOrder> open = new HashMap<>();
        snapshot.orders().forEach(order -> open.put(order.order().id(), order));
        Set<String> seen = new HashSet<>();
        for (Plan.NewRoute route : plan.routes()) {
            assertThat(seen.add(route.courierId()))
                    .as("one route for each courier")
                    .isTrue();
            Courier courier = snapshot.couriers().stream()
                    .filter(each -> each.id().equals(route.courierId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(route.version()).isEqualTo(courier.version());
            assertThat(route.orders()).isNotEmpty();
            for (long order : route.orders()) {
                OpenOrder given = open.remove(order);
                assertThat(given).as("each order goes to one courier").isNotNull();
                assertThat(given.notFor()).doesNotContain(courier.id());
            }
            checkStops(courier, route);
            checkTimes(snapshot, courier, route);
        }
        Score score = Score.of(snapshot, plan, travel);
        assertThat(score.open()).isEqualTo(open.size());
    }

    private static void checkStops(Courier courier, Plan.NewRoute route) {
        int load = courier.route().onBoard();
        Set<Long> picked = new HashSet<>();
        for (Stop stop : route.route().stops()) {
            long order = stop.order().id();
            if (stop.kind() == Stop.Kind.PICKUP) {
                load += stop.order().size();
                picked.add(order);
            } else {
                load -= stop.order().size();
                assertThat(picked.contains(order) || wasOnBoard(courier, order))
                        .as("pickup before drop-off")
                        .isTrue();
            }
            assertThat(load).isBetween(0, courier.route().capacity());
        }
        assertThat(load).isZero();
        assertThat(route.route().stops().stream()
                        .filter(stop -> !route.orders().contains(stop.order().id())))
                .as("what the courier has already stays in order")
                .containsExactlyElementsOf(courier.route().stops());
    }

    private static boolean wasOnBoard(Courier courier, long order) {
        List<Stop> stops = courier.route().stops().stream()
                .filter(stop -> stop.order().id() == order)
                .toList();
        return stops.size() == 1;
    }

    private void checkTimes(Snapshot snapshot, Courier courier, Plan.NewRoute route) {
        Map<Long, Instant> before = new HashMap<>();
        Timetable.of(courier.route(), courier.vehicle(), courier.place(), snapshot.now(), travel)
                .entries()
                .forEach(entry -> before.put(entry.stop().order().id(), entry.beginsAt()));
        Instant at = snapshot.now();
        for (Timetable.Entry entry : route.timetable().entries()) {
            Order order = entry.stop().order();
            assertThat(entry.arrivesAt()).isEqualTo(at.plusSeconds(entry.leg().seconds()));
            assertThat(entry.beginsAt()).isAfterOrEqualTo(entry.arrivesAt());
            at = entry.leavesAt();
            if (entry.stop().kind() == Stop.Kind.PICKUP) {
                assertThat(entry.beginsAt()).isAfterOrEqualTo(order.readyAt());
                continue;
            }
            assertThat(entry.beginsAt()).isAfterOrEqualTo(order.dueFrom());
            if (route.orders().contains(order.id())) {
                boolean mayBeLate = snapshot.orders().stream()
                        .anyMatch(open -> open.order().id() == order.id() && open.mayBeLate());
                assertThat(!entry.isLate() || mayBeLate).as("in time").isTrue();
            } else if (entry.isLate()) {
                assertThat(entry.beginsAt())
                        .as("nobody comes later than before because of a new order")
                        .isBeforeOrEqualTo(before.get(order.id()));
            }
        }
        assertThat(at).isBeforeOrEqualTo(courier.shiftEndsAt());
    }

    @ParameterizedTest
    @MethodSource("all")
    void theSameSnapshotAndSeedIsTheSamePlan(Strategy strategy) {
        for (long seed = 0; seed < 10; seed++) {
            Snapshot snapshot = Worlds.world(seed, 25, 8);
            assertThat(strategy.plan(snapshot, travel, Budget.of(3, 200)))
                    .isEqualTo(strategy.plan(Worlds.world(seed, 25, 8), new StraightLine(), Budget.of(3, 200)));
        }
    }

    /** The clock goes on by one with every look at it, so the time is over at every possible moment. */
    @ParameterizedTest
    @MethodSource("all")
    void isGoodWheneverTheTimeIsOver(Strategy strategy) {
        Snapshot snapshot = Worlds.world(11, 12, 5);
        int fewest = 12;
        for (int looks = 0; looks < 700; looks++) {
            AtomicLong clock = new AtomicLong();
            Plan plan = strategy.plan(
                    snapshot, travel, Budget.of(1, 1000, Duration.ofNanos(looks), clock::getAndIncrement));
            assertThat(clock.get()).isLessThan(looks + 200L);
            fewest = Math.min(fewest, Score.of(snapshot, plan, travel).open());
        }
        assertThat(strategy.plan(snapshot, travel, Budget.of(1, 1000, Duration.ZERO))
                        .routes())
                .isEmpty();
        assertThat(fewest).isLessThan(12);
    }

    /** Not for each world, but on average each strategy is worth its effort. */
    @Test
    void moreEffortLeadsToBetterPlans() {
        double[] totals = new double[3];
        int[] open = new int[3];
        for (long seed = 0; seed < 60; seed++) {
            Snapshot snapshot = Worlds.world(seed, 20, 8);
            for (int i = 0; i < 3; i++) {
                Score score = Score.of(snapshot, all().get(i).plan(snapshot, travel, Budget.of(1, 300)), travel);
                open[i] += score.open();
                totals[i] += score.cost().total();
            }
        }
        System.out.printf(
                "60 worlds with 20 orders and 8 couriers: nearest %d open, cost %.0f; matching %d, %.0f;"
                        + " insertion %d, %.0f%n",
                open[0], totals[0], open[1], totals[1], open[2], totals[2]);
        assertThat(open[1]).isLessThan(open[0]);
        assertThat(open[2]).isLessThan(open[1]);
    }

    @Test
    void goesOnTheWayOfSomebodyElse() {
        Snapshot world = Worlds.world(1, 0, 0);
        Order first = new Order(
                1,
                new Point(46.05, 14.5),
                new Point(46.07, 14.5),
                1,
                world.now(),
                world.now(),
                world.now().plusSeconds(3600));
        Order onTheWay = new Order(
                2,
                new Point(46.055, 14.5),
                new Point(46.065, 14.5),
                1,
                world.now(),
                world.now(),
                world.now().plusSeconds(3600));
        Courier busy = new Courier(
                "busy",
                1,
                Vehicle.CAR,
                first.pickup(),
                world.now().plusSeconds(7200),
                Route.empty(4).with(first));
        Snapshot snapshot = new Snapshot(world.now(), List.of(new OpenOrder(onTheWay, false)), List.of(busy));
        for (Strategy strategy : List.of(new BatchedMatching(), new InsertionSearch())) {
            assertThat(strategy.plan(snapshot, travel, Budget.of(1, 10))
                            .routes()
                            .getFirst()
                            .route()
                            .stops())
                    .extracting(stop -> stop.order().id())
                    .containsExactly(1L, 2L, 2L, 1L);
        }
    }
}
