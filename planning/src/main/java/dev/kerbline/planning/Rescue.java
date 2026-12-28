package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds orders whose courier has fallen behind, while somebody else could still keep the promise. */
public final class Rescue {

    /** An order that should leave its courier. */
    public record Behind(long order, String courierId, long version) {}

    private Rescue() {}

    /**
     * Looks at all orders that wait at the shop for their courier.
     *
     * @param snapshot with the couriers and their routes. Its open orders do not matter
     * @param movable orders that may leave their courier
     * @param refusals couriers who would not get an order, for example because they have just rejected it
     * @param tolerance less than so much too late is not worth the trouble
     */
    public static List<Behind> find(
            Snapshot snapshot,
            Set<Long> movable,
            Map<Long, Set<String>> refusals,
            Duration tolerance,
            TravelTimes travel,
            Budget budget) {
        Map<Long, Behind> behind = new HashMap<>();
        List<OpenOrder> open = new ArrayList<>();
        List<Courier> couriers = new ArrayList<>();
        for (Courier courier : snapshot.couriers()) {
            Courier without = courier;
            for (Order order : late(courier, snapshot, tolerance, travel)) {
                if (movable.contains(order.id())) {
                    behind.put(order.id(), new Behind(order.id(), courier.id(), courier.version()));
                    Set<String> notFor = new HashSet<>(refusals.getOrDefault(order.id(), Set.of()));
                    notFor.add(courier.id());
                    open.add(new OpenOrder(order, false, notFor));
                    without = new Courier(
                            without.id(),
                            without.version(),
                            without.vehicle(),
                            without.place(),
                            without.shiftEndsAt(),
                            without.route().without(order.id()));
                }
            }
            couriers.add(without);
        }
        if (open.isEmpty()) {
            return List.of();
        }
        return new BatchedMatching()
                .plan(new Snapshot(snapshot.now(), open, couriers), travel, budget).routes().stream()
                        .flatMap(route -> route.orders().stream())
                        .sorted()
                        .map(behind::get)
                        .toList();
    }

    private static List<Order> late(Courier courier, Snapshot snapshot, Duration tolerance, TravelTimes travel) {
        Set<Long> waiting = new HashSet<>();
        List<Order> late = new ArrayList<>();
        for (Timetable.Entry entry : Timetable.of(
                        courier.route(), courier.vehicle(), courier.place(), snapshot.now(), travel)
                .entries()) {
            Order order = entry.stop().order();
            if (entry.stop().kind() == Stop.Kind.PICKUP) {
                waiting.add(order.id());
            } else if (waiting.contains(order.id())
                    && entry.spare().plus(tolerance).isNegative()) {
                late.add(order);
            }
        }
        return late;
    }
}
