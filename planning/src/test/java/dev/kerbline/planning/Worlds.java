package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Invented snapshots. The same seed is the same world. */
final class Worlds {

    static final Instant NOW = Instant.parse("2026-12-28T12:00:00Z");

    private static final List<Vehicle> VEHICLES = List.of(Vehicle.BIKE, Vehicle.SCOOTER, Vehicle.CAR);

    private Worlds() {}

    static Snapshot world(long seed, int orders, int couriers) {
        return world(seed, orders, couriers, 3);
    }

    /** With at most so many orders that each courier has already. */
    static Snapshot world(long seed, int orders, int couriers, int present) {
        Random random = new Random(seed);
        List<Courier> on = new ArrayList<>();
        long id = 1000;
        for (int c = 0; c < couriers; c++) {
            int capacity = 4 + random.nextInt(9);
            Route route = Route.empty(capacity);
            for (int i = random.nextInt(present + 1); i > 0; i--) {
                Order order = order(id++, random);
                if (order.size() > capacity) {
                    continue;
                }
                int pickup = random.nextInt(route.stops().size() + 1);
                int dropoff = pickup + random.nextInt(route.stops().size() + 1 - pickup);
                try {
                    route = route.with(order, pickup, dropoff);
                } catch (Route.ImpossibleRoute e) {
                    route = route.with(order);
                }
                if (random.nextInt(3) == 0 && route.stops().getFirst().order().id() == order.id()) {
                    route = route.afterPickup(order.id());
                }
            }
            on.add(new Courier(
                    "c" + c,
                    c,
                    VEHICLES.get(random.nextInt(3)),
                    place(random),
                    NOW.plusSeconds(600 + random.nextInt(4 * 3600)),
                    route));
        }
        List<OpenOrder> open = new ArrayList<>();
        for (int o = 0; o < orders; o++) {
            open.add(new OpenOrder(
                    order(o, random),
                    random.nextInt(4) == 0,
                    random.nextInt(5) == 0 ? Set.of("c" + random.nextInt(6)) : Set.of()));
        }
        return new Snapshot(NOW, open, on);
    }

    private static Point place(Random random) {
        return new Point(46.03 + random.nextDouble() * 0.05, 14.46 + random.nextDouble() * 0.08);
    }

    private static Order order(long id, Random random) {
        Instant ready = NOW.plusSeconds(random.nextInt(-600, 1200));
        Instant from = ready.plusSeconds(random.nextInt(900));
        return new Order(
                id,
                place(random),
                place(random),
                1 + random.nextInt(5),
                ready,
                from,
                from.plusSeconds(900 + random.nextInt(3600)));
    }
}
