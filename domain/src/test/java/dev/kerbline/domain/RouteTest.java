package dev.kerbline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

class RouteTest {

    private static final Instant NOON = Instant.parse("2026-12-28T12:00:00Z");

    static Order order(long id, int size) {
        return new Order(id, new Point(46.05, 14.5), new Point(46.06, 14.51), size, NOON, NOON, NOON.plusSeconds(1800));
    }

    @Test
    void knowsWhatIsOnBoard() {
        Order carried = order(1, 2);
        Route route = new Route(6, List.of(Stop.dropoff(carried))).with(order(2, 4), 0, 1);

        assertThat(route.onBoard()).isEqualTo(2);
        assertThat(route.loads()).containsExactly(6, 4, 0);
        assertThat(route.afterPickup(2).onBoard()).isEqualTo(6);
        assertThat(route.without(1).loads()).containsExactly(4, 0);
    }

    @Test
    void refusesWhatNobodyCanRide() {
        Order one = order(1, 4);
        assertThatThrownBy(() -> new Route(3, List.of(Stop.pickup(one), Stop.dropoff(one))))
                .isInstanceOf(Route.ImpossibleRoute.class)
                .hasMessageContaining("4 units");
        assertThatThrownBy(() -> new Route(3, List.of(Stop.dropoff(one)))).hasMessageContaining("4 units");
        assertThatThrownBy(() -> new Route(6, List.of(Stop.pickup(one)))).hasMessageContaining("never dropped");
        assertThatThrownBy(() -> new Route(6, List.of(Stop.dropoff(one), Stop.pickup(one))))
                .hasMessageContaining("before it is picked up");
        assertThatThrownBy(() -> Route.empty(6).with(one).with(one)).isInstanceOf(Route.ImpossibleRoute.class);
        // With other sizes at both ends nobody could say what is on board.
        assertThatThrownBy(() -> new Route(4, List.of(Stop.pickup(order(1, 6)), Stop.dropoff(order(1, 1)))))
                .hasMessageContaining("another one");
    }

    /** Compares with riding the route and looking into the bag at every stop. */
    @Property
    void everyListOfStopsIsJudgedLikeARide(
            @ForAll @IntRange(min = 1, max = 4) int orders,
            @ForAll @IntRange(min = 1, max = 8) int capacity,
            @ForAll long seed) {
        Random random = new Random(seed);
        List<Stop> stops = new ArrayList<>();
        Map<Long, Integer> bag = new HashMap<>();
        for (long id = 1; id <= orders; id++) {
            Order order = order(id, 1 + random.nextInt(4));
            stops.add(Stop.dropoff(order));
            if (random.nextInt(3) > 0) {
                stops.add(Stop.pickup(order));
            } else {
                bag.put(id, order.size());
            }
        }
        Collections.shuffle(stops, random);

        assertThat(Route.isPossible(capacity, stops)).isEqualTo(canRide(capacity, stops, bag));
    }

    private static boolean canRide(int capacity, List<Stop> stops, Map<Long, Integer> bag) {
        if (sum(bag) > capacity) {
            return false;
        }
        for (Stop stop : stops) {
            if (stop.kind() == Stop.Kind.PICKUP) {
                bag.put(stop.order().id(), stop.order().size());
            } else if (bag.remove(stop.order().id()) == null) {
                return false;
            }
            if (sum(bag) > capacity) {
                return false;
            }
        }
        return bag.isEmpty();
    }

    private static int sum(Map<Long, Integer> bag) {
        return bag.values().stream().mapToInt(Integer::intValue).sum();
    }
}
