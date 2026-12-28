package dev.kerbline.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The stops that a courier still has to make, in order. An order that is on board has only a drop-off. There is no
 * route that forgets a drop-off, goes there before the pickup or loads more than the courier can carry.
 */
public record Route(int capacity, List<Stop> stops) {

    public Route {
        stops = List.copyOf(stops);
        problem(capacity, stops).ifPresent(problem -> {
            throw new ImpossibleRoute(problem);
        });
    }

    /** A route that nobody can ride. */
    public static final class ImpossibleRoute extends IllegalArgumentException {

        private static final long serialVersionUID = 1L;

        ImpossibleRoute(String message) {
            super(message);
        }
    }

    public static Route empty(int capacity) {
        return new Route(capacity, List.of());
    }

    /** Whether somebody can ride it. */
    public static boolean isPossible(int capacity, List<Stop> stops) {
        return problem(capacity, stops).isEmpty();
    }

    private static Optional<String> problem(int capacity, List<Stop> stops) {
        int load = onBoard(stops);
        Set<Long> toDrop = new HashSet<>();
        Map<Long, Order> picked = new HashMap<>();
        Set<Long> dropped = new HashSet<>();
        for (Stop stop : stops) {
            if (load > capacity) {
                break;
            }
            long order = stop.order().id();
            load += stop.load();
            if (stop.kind() == Stop.Kind.PICKUP) {
                if (dropped.contains(order)) {
                    return Optional.of("Order %d is dropped before it is picked up".formatted(order));
                }
                if (picked.put(order, stop.order()) != null) {
                    return Optional.of("Order %d is picked up twice".formatted(order));
                }
                toDrop.add(order);
            } else {
                if (!dropped.add(order)) {
                    return Optional.of("Order %d is dropped twice".formatted(order));
                }
                if (toDrop.remove(order) && !stop.order().equals(picked.get(order))) {
                    return Optional.of("Order %d is another one when it is dropped".formatted(order));
                }
            }
        }
        if (load > capacity) {
            return Optional.of("%d units are more than the %d that fit".formatted(load, capacity));
        }
        return toDrop.isEmpty() ? Optional.empty() : Optional.of("Orders %s are never dropped".formatted(toDrop));
    }

    private static int onBoard(List<Stop> stops) {
        // Every drop-off frees its units and every pickup takes them, so what is left over was there before.
        return -stops.stream().mapToInt(Stop::load).sum();
    }

    /** Units on board before the first stop. */
    public int onBoard() {
        return onBoard(stops);
    }

    /** Units on board after each stop. */
    public List<Integer> loads() {
        List<Integer> loads = new ArrayList<>(stops.size());
        int load = onBoard();
        for (Stop stop : stops) {
            load += stop.load();
            loads.add(load);
        }
        return loads;
    }

    /** The same route without the stops of an order. */
    public Route without(long order) {
        return new Route(
                capacity,
                stops.stream().filter(stop -> stop.order().id() != order).toList());
    }

    /** The same route after a pickup, wherever that was in the list. */
    public Route afterPickup(long order) {
        return new Route(
                capacity,
                stops.stream()
                        .filter(stop -> stop.order().id() != order || stop.kind() == Stop.Kind.DROPOFF)
                        .toList());
    }

    /** The same route with an order at the end. */
    public Route with(Order order) {
        return with(order, stops.size(), stops.size());
    }

    /**
     * The same route with an order in between.
     *
     * @param pickup how many of the present stops are made before the pickup
     * @param dropoff how many of the present stops are made before the drop-off
     */
    public Route with(Order order, int pickup, int dropoff) {
        List<Stop> all = new ArrayList<>(stops.size() + 2);
        all.addAll(stops.subList(0, pickup));
        all.add(Stop.pickup(order));
        all.addAll(stops.subList(pickup, dropoff));
        all.add(Stop.dropoff(order));
        all.addAll(stops.subList(dropoff, stops.size()));
        return new Route(capacity, all);
    }
}
