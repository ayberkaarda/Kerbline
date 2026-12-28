package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Route;
import dev.kerbline.geo.GridIndex;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives each order to the courier who is nearest to the shop and can keep the promise, one after the other, the most
 * urgent first. A new order goes to the end of the route. Simple to explain and the measure for the other strategies.
 */
public final class NearestCourier implements Strategy {

    @Override
    public String name() {
        return "nearest";
    }

    @Override
    public Plan plan(Snapshot snapshot, TravelTimes travel, Budget budget) {
        Map<String, Plan.NewRoute> routes = new LinkedHashMap<>();
        List<OpenOrder> urgentFirst = snapshot.orders().stream()
                .sorted(Comparator.comparing((OpenOrder open) -> open.order().dueUntil())
                        .thenComparingLong(open -> open.order().id()))
                .toList();
        Map<String, Courier> couriers = new HashMap<>();
        GridIndex<String> index = snapshot.index();
        snapshot.couriers().forEach(courier -> couriers.put(courier.id(), courier));
        for (OpenOrder open : urgentFirst) {
            if (budget.isOver()) {
                break;
            }
            Plan.NewRoute best = null;
            Duration leastLate = null;
            for (GridIndex.Neighbour<String> near : index.nearest(open.order().pickup())) {
                Courier courier = couriers.get(near.key());
                if (open.notFor().contains(courier.id())) {
                    continue;
                }
                Plan.NewRoute before = routes.get(courier.id());
                Plan.NewRoute after = append(courier, before, open.order(), snapshot, travel);
                if (after == null) {
                    continue;
                }
                Duration late = after.timetable().lateness().minus(latenessBefore(courier, before, snapshot, travel));
                if (late.isZero()) {
                    best = after;
                    break;
                }
                if (open.mayBeLate() && (leastLate == null || late.compareTo(leastLate) < 0)) {
                    best = after;
                    leastLate = late;
                }
            }
            if (best != null) {
                routes.put(best.courierId(), best);
            }
        }
        return new Plan(List.copyOf(routes.values()));
    }

    /** The route with the order at the end, or null if it does not fit into the vehicle or the shift. */
    private static Plan.NewRoute append(
            Courier courier, Plan.NewRoute before, Order order, Snapshot snapshot, TravelTimes travel) {
        // The vehicle is empty at the end of the route.
        if (order.size() > courier.route().capacity()) {
            return null;
        }
        Route route = (before == null ? courier.route() : before.route()).with(order);
        Timetable timetable = Timetable.of(route, courier.vehicle(), courier.place(), snapshot.now(), travel);
        if (timetable.endsAt(snapshot.now()).isAfter(courier.shiftEndsAt())) {
            return null;
        }
        List<Long> orders = new ArrayList<>(before == null ? List.of() : before.orders());
        orders.add(order.id());
        return new Plan.NewRoute(courier.id(), courier.version(), orders, route, timetable);
    }

    /** Promises that are broken already are not the fault of the new order. */
    private static Duration latenessBefore(
            Courier courier, Plan.NewRoute before, Snapshot snapshot, TravelTimes travel) {
        return before != null
                ? before.timetable().lateness()
                : Timetable.of(courier.route(), courier.vehicle(), courier.place(), snapshot.now(), travel)
                        .lateness();
    }
}
