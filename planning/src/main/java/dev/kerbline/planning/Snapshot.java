package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.GridIndex;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * The world at the beginning of a planning round. A strategy sees nothing else, so the same snapshot leads to the same
 * plan. The world goes on meanwhile, which is noticed when the plan is stored.
 */
public record Snapshot(Instant now, List<OpenOrder> orders, List<Courier> couriers) {

    private static final double CELL_METERS = 500;

    public Snapshot {
        orders = List.copyOf(orders);
        couriers = List.copyOf(couriers);
    }

    /** Where the couriers are. Made anew for each round, so it cannot be older than the rest. */
    GridIndex<String> index() {
        GridIndex<String> index = new GridIndex<>(
                CELL_METERS,
                couriers.isEmpty() ? 0 : couriers.getFirst().place().latitude());
        couriers.forEach(courier -> index.put(courier.id(), courier.place()));
        return index;
    }

    /**
     * An order without a courier.
     *
     * @param mayBeLate if nobody can keep the promise any more. Before that, it waits for somebody who can
     * @param notFor couriers who do not get it, for example because they have just rejected it
     */
    public record OpenOrder(Order order, boolean mayBeLate, Set<String> notFor) {

        public OpenOrder {
            notFor = Set.copyOf(notFor);
        }

        public OpenOrder(Order order, boolean mayBeLate) {
            this(order, mayBeLate, Set.of());
        }
    }

    /**
     * A courier who can be planned with: on duty, and heard of a moment ago.
     *
     * @param version changes with every change of the route
     */
    public record Courier(String id, long version, Vehicle vehicle, Point place, Instant shiftEndsAt, Route route) {}
}
