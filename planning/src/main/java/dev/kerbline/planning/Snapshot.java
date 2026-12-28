package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Vehicle;
import java.time.Instant;
import java.util.List;

/**
 * The world at the beginning of a planning round. A strategy sees nothing else, so the same snapshot leads to the same
 * plan. The world goes on meanwhile, which is noticed when the plan is stored.
 */
public record Snapshot(Instant now, List<OpenOrder> orders, List<Courier> couriers) {

    public Snapshot {
        orders = List.copyOf(orders);
        couriers = List.copyOf(couriers);
    }

    /**
     * An order without a courier.
     *
     * @param mayBeLate if nobody can keep the promise any more. Before that, it waits for somebody who can
     */
    public record OpenOrder(Order order, boolean mayBeLate) {}

    /**
     * A courier who can be planned with: on duty, and heard of a moment ago.
     *
     * @param version changes with every change of the route
     */
    public record Courier(String id, long version, Vehicle vehicle, Point place, Instant shiftEndsAt, Route route) {}
}
