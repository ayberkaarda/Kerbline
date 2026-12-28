package dev.kerbline.planning;

import dev.kerbline.domain.Route;
import java.util.List;

/** What a planning round came to. Couriers without a new order are not in it. */
public record Plan(List<NewRoute> routes) {

    public Plan {
        routes = List.copyOf(routes);
    }

    /**
     * A courier gets orders.
     *
     * @param version of the courier in the snapshot. If it is another one by now, this part of the plan is void
     * @param orders the new ones among the stops
     */
    public record NewRoute(String courierId, long version, List<Long> orders, Route route, Timetable timetable) {

        public NewRoute {
            orders = List.copyOf(orders);
        }
    }
}
