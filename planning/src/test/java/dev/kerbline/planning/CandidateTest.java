package dev.kerbline.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.StraightLine;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CandidateTest {

    private static final Instant NOW = Worlds.NOW;
    private static final Point SHOP = new Point(46.050, 14.500);
    private static final Point HOME = new Point(46.060, 14.500);

    private final StraightLine travel = new StraightLine();

    private static Order order(long id, int size, int minutes) {
        return new Order(id, SHOP, HOME, size, NOW, NOW, NOW.plus(Duration.ofMinutes(minutes)));
    }

    private static Courier courier(String id, double latitude, int capacity, int shiftMinutes, Order... orders) {
        Route route = Route.empty(capacity);
        for (Order order : orders) {
            route = route.with(order);
        }
        return new Courier(
                id, 3, Vehicle.SCOOTER, new Point(latitude, 14.5), NOW.plus(Duration.ofMinutes(shiftMinutes)), route);
    }

    @Test
    void saysWhatStandsAgainstEachCourier() {
        Snapshot snapshot = new Snapshot(
                NOW,
                List.of(new OpenOrder(order(1, 3, 20), false, Set.of("rejected"))),
                List.of(
                        courier("small", 46.05, 2, 240),
                        courier("far", 46.15, 6, 240),
                        courier("tired", 46.05, 6, 5),
                        courier("rejected", 46.05, 6, 240),
                        courier("free", 46.049, 6, 240),
                        // Has to bring one order after the other, and the present one is urgent.
                        courier("busy", 46.05, 3, 240, order(9, 3, 7))));
        List<Candidate> candidates = Candidate.forFirst(snapshot, travel);

        assertThat(candidates).extracting(Candidate::courierId).first().isEqualTo("free");
        assertThat(candidates)
                .filteredOn(one -> !one.courierId().equals("busy"))
                .extracting(Candidate::courierId, one -> one.obstacle().orElse(null))
                .containsExactlyInAnyOrder(
                        tuple("free", null),
                        tuple("rejected", Obstacle.REFUSED),
                        tuple("tired", Obstacle.SHIFT_ENDS),
                        tuple("far", Obstacle.TOO_LATE),
                        tuple("small", Obstacle.TOO_BIG));
        assertThat(candidates)
                .last()
                .satisfies(small -> assertThat(small.route()).isEmpty());
        // Insisting is possible: there is a route, only the rule is broken.
        assertThat(candidates)
                .filteredOn(one -> one.courierId().equals("tired"))
                .singleElement()
                .satisfies(tired -> {
                    assertThat(tired.route().orElseThrow().stops()).hasSize(2);
                    assertThat(tired.minutes()).isPositive();
                    assertThat(tired.deliveryAt().orElseThrow())
                            .isAfter(tired.pickupAt().orElseThrow());
                });
    }

    @Test
    void namesTheOrderThatWouldSuffer() {
        Courier busy = courier("busy", 46.05, 6, 240, order(9, 3, 7));
        Order hasty = new Order(1, SHOP, new Point(46.045, 14.5), 1, NOW, NOW, NOW.plus(Duration.ofMinutes(6)));
        Snapshot snapshot = new Snapshot(NOW, List.of(new OpenOrder(hasty, false)), List.of(busy));

        assertThat(Candidate.forFirst(snapshot, travel)).singleElement().satisfies(one -> {
            assertThat(one.obstacle()).contains(Obstacle.BREAKS_PROMISE);
            assertThat(one.obstacleOrder()).contains(9L);
        });
    }

    @Test
    void theTermsOfAPlanAddUpToItsCost() {
        for (long seed = 0; seed < 30; seed++) {
            Snapshot snapshot = Worlds.world(seed, 1, 6);
            Plan plan = new BatchedMatching().plan(snapshot, travel, Budget.of(1, 1));
            Map<Long, List<Candidate>> explained = Candidate.explain(snapshot, plan, travel, 5);
            assertThat(explained).hasSize(plan.routes().size());
            explained.values().forEach(candidates -> {
                Candidate chosen = candidates.getFirst();
                assertThat(candidates).hasSize(5).filteredOn(Candidate::chosen).containsExactly(chosen);
                assertThat(chosen.obstacle()).isEmpty();
                assertThat(chosen.courierId())
                        .isEqualTo(plan.routes().getFirst().courierId());
                assertThat(chosen.route()).contains(plan.routes().getFirst().route());
                assertThat(chosen.cost().total())
                        .isCloseTo(Score.of(snapshot, plan, travel).cost().total(), within(1e-6));
                // Nobody of the others could have done it for less.
                assertThat(candidates)
                        .filteredOn(one -> one.obstacle().isEmpty())
                        .allSatisfy(one -> assertThat(one.cost().total())
                                .isGreaterThanOrEqualTo(chosen.cost().total() - 1e-6));
            });
        }
    }

    @Test
    void anOrderIsRescuedOnlyIfSomebodyElseCanKeepThePromise() {
        Courier behind = courier("behind", 46.10, 6, 240, order(5, 2, 20));
        Snapshot alone = new Snapshot(NOW, List.of(), List.of(behind));
        Snapshot helped = new Snapshot(NOW, List.of(), List.of(behind, courier("near", 46.049, 6, 240)));
        Budget budget = Budget.of(1, 1);

        assertThat(Rescue.find(alone, Set.of(5L), Duration.ofMinutes(2), travel, budget))
                .isEmpty();
        assertThat(Rescue.find(helped, Set.of(5L), Duration.ofMinutes(2), travel, budget))
                .containsExactly(new Rescue.Behind(5, "behind", 3));
        assertThat(Rescue.find(helped, Set.of(), Duration.ofMinutes(2), travel, budget))
                .as("pinned")
                .isEmpty();
        assertThat(Rescue.find(helped, Set.of(5L), Duration.ofHours(2), travel, budget))
                .as("not worth the trouble")
                .isEmpty();
        Courier onBoard = new Courier(
                "behind",
                3,
                Vehicle.SCOOTER,
                behind.place(),
                behind.shiftEndsAt(),
                behind.route().afterPickup(5));
        assertThat(Rescue.find(
                        new Snapshot(NOW, List.of(), List.of(onBoard, courier("near", 46.049, 6, 240))),
                        Set.of(5L),
                        Duration.ZERO,
                        travel,
                        budget))
                .isEmpty();
    }
}
