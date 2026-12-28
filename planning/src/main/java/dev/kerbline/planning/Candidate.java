package dev.kerbline.planning;

import dev.kerbline.domain.Route;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Snapshot.Courier;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What it would mean if a courier took an order, at the best place in the route.
 *
 * @param version of the courier when this was found out
 * @param chosen whether this is the one of the plan
 * @param cost what it costs more than without the order
 * @param obstacle why the rules do not allow it. A dispatcher can still insist, except if it is too big
 * @param obstacleOrder the accepted order that would come too late because of it
 * @param minutes for how long the rule would be broken
 * @param pickupAt when it would be fetched
 * @param deliveryAt when the recipient would get it
 * @param route all stops of the courier with the order
 */
public record Candidate(
        String courierId,
        long version,
        boolean chosen,
        Cost cost,
        Optional<Obstacle> obstacle,
        Optional<Long> obstacleOrder,
        double minutes,
        Optional<Instant> pickupAt,
        Optional<Instant> deliveryAt,
        Optional<Route> route) {

    /** The chosen one, then those who could do it, the cheapest first, then the others. */
    private static final Comparator<Candidate> BEST_FIRST = Comparator.comparing((Candidate one) -> !one.chosen)
            .thenComparing(one -> one.obstacle.isPresent())
            .thenComparing(one -> one.pickupAt.isEmpty())
            .thenComparingDouble(one -> one.obstacle.isPresent() ? one.minutes : one.cost.total())
            .thenComparing(Candidate::courierId);

    /** All couriers of a snapshot for its first order. */
    public static List<Candidate> forFirst(Snapshot snapshot, TravelTimes travel) {
        Routing routing = new Routing(snapshot, travel);
        List<Candidate> candidates = new ArrayList<>();
        for (int c = 0; c < routing.couriers(); c++) {
            candidates.add(trial(snapshot, routing, c, routing.present(c), 0));
        }
        candidates.sort(BEST_FIRST);
        return List.copyOf(candidates);
    }

    /**
     * Why each order of a plan went where it did: the courier who has it and the ones who are nearest to the shop, each
     * of them with everything else that the plan gives them.
     *
     * @param count how many couriers are looked at for each order
     */
    public static Map<Long, List<Candidate>> explain(Snapshot snapshot, Plan plan, TravelTimes travel, int count) {
        Routing routing = new Routing(snapshot, travel);
        Map<String, Integer> numbers = new HashMap<>();
        for (int c = 0; c < routing.couriers(); c++) {
            numbers.put(snapshot.couriers().get(c).id(), c);
        }
        int[][] routes = new int[routing.couriers()][];
        for (int c = 0; c < routes.length; c++) {
            routes[c] = routing.present(c);
        }
        Map<Long, Integer> courierOf = new HashMap<>();
        for (Plan.NewRoute route : plan.routes()) {
            int courier = numbers.get(route.courierId());
            routes[courier] = routing.numbers(courier, route);
            route.orders().forEach(order -> courierOf.put(order, courier));
        }
        Routing.Nearby[] nearest = routing.nearest();
        Map<Long, List<Candidate>> explained = new LinkedHashMap<>();
        for (int o = 0; o < routing.open(); o++) {
            Integer chosen = courierOf.get(snapshot.orders().get(o).order().id());
            if (chosen == null) {
                continue;
            }
            List<Candidate> candidates = new ArrayList<>();
            // As the plan has it. Some strategies do not take the cheapest place in the route.
            Routing.Trial taken = routing.trial(chosen, Routing.remove(routes[chosen], o), routes[chosen]);
            candidates.add(of(snapshot, routing, chosen, o, true, taken, Optional.of(routes[chosen])));
            for (int i = 0; candidates.size() < count; i++) {
                int c = nearest[o].get(i);
                if (c < 0) {
                    break;
                }
                if (c != chosen) {
                    candidates.add(trial(snapshot, routing, c, routes[c], o));
                }
            }
            candidates.sort(BEST_FIRST);
            explained.put(snapshot.orders().get(o).order().id(), List.copyOf(candidates));
        }
        return explained;
    }

    private static Candidate trial(Snapshot snapshot, Routing routing, int number, int[] stops, int order) {
        Routing.Trial trial = routing.trial(number, stops, order);
        Optional<int[]> with =
                trial.at().isPossible() ? Optional.of(Routing.insert(stops, order, trial.at())) : Optional.empty();
        return of(snapshot, routing, number, order, false, trial, with);
    }

    /** @param with all stops of the courier with the order, if that is possible at all */
    private static Candidate of(
            Snapshot snapshot,
            Routing routing,
            int number,
            int order,
            boolean isChosen,
            Routing.Trial trial,
            Optional<int[]> with) {
        Courier courier = snapshot.couriers().get(number);
        Obstacle obstacle =
                trial.obstacle() == null && routing.isRefused(number, order) ? Obstacle.REFUSED : trial.obstacle();
        return new Candidate(
                courier.id(),
                courier.version(),
                isChosen,
                trial.cost(),
                Optional.ofNullable(obstacle),
                trial.obstacleOrder() < 0 ? Optional.empty() : Optional.of(trial.obstacleOrder()),
                trial.broken() / 60_000.0,
                with.map(all -> routing.begins(number, all, 2 * order)),
                with.map(all -> routing.begins(number, all, 2 * order + 1)),
                with.map(all -> routing.route(number, all)));
    }
}
