package dev.kerbline.planning;

import dev.kerbline.geo.TravelTimes;
import java.util.HashMap;
import java.util.Map;

/**
 * How good a plan is. More orders with a courier are always better, and among plans with the same number the cheaper
 * one is.
 *
 * @param open orders that still have no courier
 */
public record Score(int open, Cost cost) implements Comparable<Score> {

    /** Rides through the plan. Every strategy is measured in the same way. */
    public static Score of(Snapshot snapshot, Plan plan, TravelTimes travel) {
        Routing routing = new Routing(snapshot, travel);
        Map<String, Integer> numbers = new HashMap<>();
        for (int i = 0; i < snapshot.couriers().size(); i++) {
            numbers.put(snapshot.couriers().get(i).id(), i);
        }
        Cost cost = Cost.NOTHING;
        int open = snapshot.orders().size();
        for (Plan.NewRoute route : plan.routes()) {
            int courier = numbers.get(route.courierId());
            int[] stops = routing.numbers(courier, route);
            if (routing.extra(courier, stops) == Routing.IMPOSSIBLE) {
                throw new IllegalArgumentException("Courier %s cannot do that".formatted(route.courierId()));
            }
            cost = cost.plus(routing.explain(courier, stops));
            open -= route.orders().size();
        }
        return new Score(open, cost);
    }

    @Override
    public int compareTo(Score other) {
        return open != other.open
                ? Integer.compare(open, other.open)
                : Double.compare(cost.total(), other.cost.total());
    }
}
