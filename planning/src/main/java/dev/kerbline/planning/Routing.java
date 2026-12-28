package dev.kerbline.planning;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.GridIndex;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A snapshot in numbers, so that a search can look at thousands of routes. Couriers and orders have the numbers of
 * their place in a list: the open orders first, then those that couriers have already. A stop is twice the number of
 * the order, plus one for the drop-off. Times are milliseconds after the beginning of the round.
 *
 * <p>The rules are here, for all strategies: what fits, which promises must not be broken, and what a route costs.
 * Not safe for several threads.
 */
final class Routing {

    /** The cost of what nobody can do. */
    static final double IMPOSSIBLE = Double.POSITIVE_INFINITY;

    private static final double MINUTE = 60_000;
    private static final int AT_A_STOP = (int) Timetable.AT_A_STOP.toMillis();
    private static final int SPARE = Cost.SPARE_MINUTES * 60_000;
    /** Longer than any shift. Far enough from the largest number that nothing overflows when it is added up. */
    private static final int FOREVER = Integer.MAX_VALUE / 4;

    private static final double CELL_METERS = 500;

    private final Snapshot snapshot;
    private final TravelTimes travel;
    private final List<Courier> couriers;
    private final List<Order> orders = new ArrayList<>();
    private final int open;
    private final int[][] present;
    private final int[] onBoard;
    private final int[] shiftEnds;

    private final int[] sizes;
    private final int[] opens;
    private final int[] due;
    private final boolean[] mayBeLate;
    /** When accepted orders are handed over if nothing changes. */
    private final int[] accepted;

    private final Point[] places;
    /**
     * For each courier and each stop: the time from every place, or -1 if nobody has asked yet. Couriers with the same
     * vehicle share it.
     */
    private final List<int[][]> rides;

    private final double[] before;
    private final Terms terms = new Terms();

    /** What the last evaluation came to, in milliseconds. */
    private static final class Terms {
        private long riding;
        private long waiting;
        private long delay;
        private long tight;
        private long late;
        /** The rule that is broken for the longest time, if that is allowed at all. */
        private long broken;

        private Obstacle obstacle;
        private int obstacleOrder;

        private void obstruct(Obstacle what, int order, long millis) {
            if (millis > broken) {
                broken = millis;
                obstacle = what;
                obstacleOrder = order;
            }
        }

        private void clear() {
            broken = 0;
            obstacle = null;
            obstacleOrder = -1;
            riding = waiting = delay = tight = late = 0;
        }

        private double total() {
            return (riding + Cost.WAITING * waiting + Cost.DELAY * delay + Cost.TIGHT * tight + Cost.LATE * late)
                    / MINUTE;
        }

        private Cost cost() {
            return new Cost(riding / MINUTE, waiting / MINUTE, delay / MINUTE, tight / MINUTE, late / MINUTE);
        }
    }

    /**
     * The best way to take an order along.
     *
     * @param cost what it costs more than without the order, or {@link #IMPOSSIBLE}
     */
    record Insertion(double cost, int pickup, int dropoff) {

        private static final Insertion NONE = new Insertion(IMPOSSIBLE, -1, -1);

        boolean isPossible() {
            return cost < IMPOSSIBLE;
        }
    }

    /**
     * A courier who takes an order along, perhaps against the rules.
     *
     * @param at the place in the route, or an impossible one if it does not even fit
     * @param obstacle what stands against it, or null
     * @param obstacleOrder the ID of the accepted order that would suffer, or -1
     * @param broken for how many milliseconds the rule is broken
     */
    record Trial(Insertion at, Cost cost, Obstacle obstacle, long obstacleOrder, long broken) {}

    Routing(Snapshot snapshot, TravelTimes travel) {
        this.snapshot = snapshot;
        this.travel = travel;
        this.couriers = snapshot.couriers();
        this.open = snapshot.orders().size();
        snapshot.orders().forEach(order -> orders.add(order.order()));
        this.present = new int[couriers.size()][];
        this.onBoard = new int[couriers.size()];
        this.shiftEnds = new int[couriers.size()];
        for (int c = 0; c < couriers.size(); c++) {
            Courier courier = couriers.get(c);
            present[c] = numbers(courier.route());
            onBoard[c] = courier.route().onBoard();
            shiftEnds[c] = millis(courier.shiftEndsAt());
        }

        int count = orders.size();
        this.sizes = orders.stream().mapToInt(Order::size).toArray();
        this.opens = new int[2 * count];
        this.due = new int[count];
        this.mayBeLate = new boolean[count];
        this.accepted = new int[count];
        this.places = new Point[2 * count + couriers.size()];
        for (int o = 0; o < count; o++) {
            Order order = orders.get(o);
            opens[2 * o] = millis(order.readyAt());
            opens[2 * o + 1] = millis(order.dueFrom());
            due[o] = millis(order.dueUntil());
            mayBeLate[o] = o >= open || snapshot.orders().get(o).mayBeLate();
            places[2 * o] = order.pickup();
            places[2 * o + 1] = order.dropoff();
        }
        for (int c = 0; c < couriers.size(); c++) {
            places[2 * count + c] = couriers.get(c).place();
        }
        Map<Vehicle, int[][]> ofVehicles = new EnumMap<>(Vehicle.class);
        this.rides = couriers.stream()
                .map(courier -> ofVehicles.computeIfAbsent(courier.vehicle(), _ -> new int[2 * count][]))
                .toList();

        // Without a limit first, to see what the couriers come to if nothing changes.
        Arrays.fill(accepted, Integer.MAX_VALUE);
        this.before = new double[couriers.size()];
        for (int c = 0; c < couriers.size(); c++) {
            int[] times = begins(c, present[c]);
            for (int i = 0; i < times.length; i++) {
                accepted[present[c][i] / 2] = times[i];
            }
            before[c] = cost(c, present[c], present[c].length);
        }
    }

    private int[] numbers(Route route) {
        int[] stops = new int[route.stops().size()];
        List<Long> known = new ArrayList<>();
        int first = orders.size();
        for (int i = 0; i < stops.length; i++) {
            Stop stop = route.stops().get(i);
            int at = known.indexOf(stop.order().id());
            if (at < 0) {
                at = known.size();
                known.add(stop.order().id());
                orders.add(stop.order());
            }
            stops[i] = 2 * (first + at) + (stop.kind() == Stop.Kind.DROPOFF ? 1 : 0);
        }
        return stops;
    }

    private int millis(Instant time) {
        return Math.clamp(Duration.between(snapshot.now(), time).toMillis(), -FOREVER, FOREVER);
    }

    int couriers() {
        return couriers.size();
    }

    /** How many orders have no courier. They have the numbers from 0 on. */
    int open() {
        return open;
    }

    /** The stops that a courier has already. */
    int[] present(int courier) {
        return present[courier];
    }

    /** How far apart two orders are, in meters: from shop to shop and from door to door. */
    double apart(int a, int b) {
        return places[2 * a].metersTo(places[2 * b]) + places[2 * a + 1].metersTo(places[2 * b + 1]);
    }

    private int ride(int courier, int from, int to) {
        int[] known = rides.get(courier)[to];
        if (known == null) {
            known = new int[places.length];
            Arrays.fill(known, -1);
            rides.get(courier)[to] = known;
        }
        int millis = known[from];
        if (millis < 0) {
            long seconds = travel.between(couriers.get(courier).vehicle(), places[from], places[to])
                    .seconds();
            millis = (int) Math.min(1000 * seconds, FOREVER);
            known[from] = millis;
        }
        return millis;
    }

    private static int later(int time, int millis) {
        return (int) Math.min((long) time + millis, 2L * FOREVER);
    }

    private int[] begins(int courier, int[] stops) {
        int[] times = new int[stops.length];
        int at = 0;
        int place = places.length - couriers.size() + courier;
        for (int i = 0; i < stops.length; i++) {
            times[i] = Math.max(later(at, ride(courier, place, stops[i])), opens[stops[i]]);
            at = later(times[i], AT_A_STOP);
            place = stops[i];
        }
        return times;
    }

    /**
     * What a route costs, or {@link #IMPOSSIBLE}. It must not carry too much, take longer than the shift, break the
     * promise of a new order that may not be late, or make an accepted order later than its promise and than it was.
     */
    private double cost(int courier, int[] stops, int length) {
        return cost(courier, stops, length, false);
    }

    /**
     * The same.
     *
     * @param isForced whether promises and shifts may be broken. The terms say by how much
     */
    private double cost(int courier, int[] stops, int length, boolean isForced) {
        terms.clear();
        int load = onBoard[courier];
        int capacity = couriers.get(courier).route().capacity();
        int at = 0;
        int place = places.length - couriers.size() + courier;
        for (int i = 0; i < length; i++) {
            int stop = stops[i];
            int order = stop >> 1;
            int ride = ride(courier, place, stop);
            int arrives = later(at, ride);
            int begins = Math.max(arrives, opens[stop]);
            terms.riding += ride;
            terms.waiting += begins - arrives;
            if ((stop & 1) == 0) {
                load += sizes[order];
                if (load > capacity) {
                    return IMPOSSIBLE;
                }
            } else {
                load -= sizes[order];
                int spare = due[order] - begins;
                boolean isNew = order < open;
                if (spare < 0) {
                    if (isNew ? !mayBeLate[order] : begins > accepted[order]) {
                        if (!isForced) {
                            return IMPOSSIBLE;
                        }
                        if (isNew) {
                            terms.obstruct(Obstacle.TOO_LATE, -1, -spare);
                        } else {
                            terms.obstruct(
                                    Obstacle.BREAKS_PROMISE, order, begins - Math.max(due[order], accepted[order]));
                        }
                    }
                    terms.late -= spare;
                }
                terms.tight += Math.clamp((long) SPARE - spare, 0, SPARE);
                if (!isNew && begins > accepted[order]) {
                    terms.delay += begins - accepted[order];
                }
            }
            at = later(begins, AT_A_STOP);
            place = stop;
        }
        if (length > 0 && at > shiftEnds[courier]) {
            if (!isForced) {
                return IMPOSSIBLE;
            }
            terms.obstruct(Obstacle.SHIFT_ENDS, -1, at - shiftEnds[courier]);
        }
        return terms.total();
    }

    /** What the new orders of a route cost, compared to the route without them. */
    double extra(int courier, int[] stops) {
        double cost = cost(courier, stops, stops.length);
        // Somebody who cannot finish in the shift anyway gets nothing new.
        return before[courier] == IMPOSSIBLE
                ? (stops.length == present[courier].length ? 0 : IMPOSSIBLE)
                : cost - before[courier];
    }

    /** The same with all its terms. Only for a route that is possible. */
    Cost explain(int courier, int[] stops) {
        cost(courier, present[courier], present[courier].length);
        Cost without = terms.cost();
        cost(courier, stops, stops.length);
        return terms.cost().minus(without);
    }

    /** Tries every place in a route for an order. The other stops keep their order. */
    Insertion insertion(int courier, int[] stops, int order) {
        if (sizes[order] > couriers.get(courier).route().capacity()
                || before[courier] == IMPOSSIBLE
                || isRefused(courier, order)) {
            return Insertion.NONE;
        }
        double without = cost(courier, stops, stops.length);
        int length = stops.length + 2;
        int[] with = new int[length];
        Insertion best = Insertion.NONE;
        for (int pickup = 0; pickup <= stops.length; pickup++) {
            for (int dropoff = pickup; dropoff <= stops.length; dropoff++) {
                fill(with, stops, order, pickup, dropoff);
                double cost = cost(courier, with, length) - without;
                if (cost < best.cost()) {
                    best = new Insertion(cost, pickup, dropoff);
                }
            }
        }
        return best;
    }

    /** Whether the courier does not get this open order, whatever it costs. */
    boolean isRefused(int courier, int order) {
        return snapshot.orders()
                .get(order)
                .notFor()
                .contains(couriers.get(courier).id());
    }

    /**
     * How a courier would take an order along if somebody insists, and what stands against it. A rule that is broken
     * for a short time is better than one that is broken for a long time.
     */
    Trial trial(int courier, int[] stops, int order) {
        if (sizes[order] > couriers.get(courier).route().capacity()) {
            return new Trial(Insertion.NONE, Cost.NOTHING, Obstacle.TOO_BIG, -1, 0);
        }
        cost(courier, stops, stops.length, true);
        Cost without = terms.cost();
        int[] with = new int[stops.length + 2];
        Trial best = null;
        double least = IMPOSSIBLE;
        for (int pickup = 0; pickup <= stops.length; pickup++) {
            for (int dropoff = pickup; dropoff <= stops.length; dropoff++) {
                fill(with, stops, order, pickup, dropoff);
                double total = cost(courier, with, with.length, true);
                if (total == IMPOSSIBLE) {
                    continue;
                }
                double rank = total + terms.broken / MINUTE * 1e6;
                if (rank < least) {
                    least = rank;
                    best = new Trial(
                            new Insertion(total, pickup, dropoff),
                            terms.cost().minus(without),
                            terms.obstacle,
                            terms.obstacleOrder < 0
                                    ? -1
                                    : orders.get(terms.obstacleOrder).id(),
                            terms.broken);
                }
            }
        }
        // There is always the end of the route.
        return Objects.requireNonNull(best);
    }

    /** What an order costs in a route that somebody has already decided on. */
    Trial trial(int courier, int[] without, int[] with) {
        cost(courier, without, without.length, true);
        Cost before = terms.cost();
        double total = cost(courier, with, with.length, true);
        return new Trial(
                new Insertion(total, -1, -1),
                terms.cost().minus(before),
                terms.obstacle,
                terms.obstacleOrder < 0 ? -1 : orders.get(terms.obstacleOrder).id(),
                terms.broken);
    }

    /** When the stops of a route begin. */
    Instant begins(int courier, int[] stops, int stop) {
        int[] times = begins(courier, stops);
        for (int i = 0; i < stops.length; i++) {
            if (stops[i] == stop) {
                return snapshot.now().plusMillis(times[i]);
            }
        }
        throw new IllegalArgumentException("There is no such stop");
    }

    private static void fill(int[] with, int[] stops, int order, int pickup, int dropoff) {
        System.arraycopy(stops, 0, with, 0, pickup);
        with[pickup] = 2 * order;
        System.arraycopy(stops, pickup, with, pickup + 1, dropoff - pickup);
        with[dropoff + 1] = 2 * order + 1;
        System.arraycopy(stops, dropoff, with, dropoff + 2, stops.length - dropoff);
    }

    static int[] insert(int[] stops, int order, Insertion insertion) {
        int[] with = new int[stops.length + 2];
        fill(with, stops, order, insertion.pickup(), insertion.dropoff());
        return with;
    }

    static int[] remove(int[] stops, int order) {
        return Arrays.stream(stops).filter(stop -> stop >> 1 != order).toArray();
    }

    /**
     * Couriers for an open order, the most promising first: those who are, or come, near the shop. Looks only as far as
     * somebody asks, because a round may have hundreds of orders and thousands of couriers.
     */
    final class Nearby {

        private final Iterator<GridIndex.Neighbour<Integer>> places;
        private final List<Integer> owners;
        private final BitSet known = new BitSet();
        private int[] found = new int[16];
        private int count;

        private Nearby(Iterator<GridIndex.Neighbour<Integer>> places, List<Integer> owners) {
            this.places = places;
            this.owners = owners;
        }

        /** The courier with this place in the list, or -1 if there are not so many. */
        int get(int number) {
            while (count <= number && count < couriers.size() && places.hasNext()) {
                int courier = owners.get(places.next().key());
                if (!known.get(courier)) {
                    known.set(courier);
                    if (count == found.length) {
                        found = Arrays.copyOf(found, 2 * count);
                    }
                    found[count++] = courier;
                }
            }
            return number < count ? found[number] : -1;
        }
    }

    Nearby[] nearest() {
        GridIndex<Integer> index = new GridIndex<>(
                CELL_METERS,
                couriers.isEmpty() ? 0 : couriers.getFirst().place().latitude());
        List<Integer> owners = new ArrayList<>();
        for (int c = 0; c < couriers.size(); c++) {
            index.put(owners.size(), couriers.get(c).place());
            owners.add(c);
            for (int stop : present[c]) {
                index.put(owners.size(), places[stop]);
                owners.add(c);
            }
        }
        Nearby[] nearest = new Nearby[open];
        for (int o = 0; o < open; o++) {
            nearest[o] = new Nearby(index.nearest(places[2 * o]).iterator(), owners);
        }
        return nearest;
    }

    /** The route of a courier with these stops. The domain checks it once more. */
    Route route(int courier, int[] stops) {
        return new Route(
                couriers.get(courier).route().capacity(),
                Arrays.stream(stops)
                        .mapToObj(stop -> (stop & 1) == 0
                                ? Stop.pickup(orders.get(stop >> 1))
                                : Stop.dropoff(orders.get(stop >> 1)))
                        .toList());
    }

    /** Back to words. */
    Plan plan(int[][] routes) {
        List<Plan.NewRoute> changed = new ArrayList<>();
        for (int c = 0; c < routes.length; c++) {
            Courier courier = couriers.get(c);
            List<Long> added = Arrays.stream(routes[c])
                    .filter(stop -> stop >> 1 < open && (stop & 1) == 0)
                    .mapToObj(stop -> orders.get(stop >> 1).id())
                    .toList();
            if (!added.isEmpty()) {
                Route route = route(c, routes[c]);
                changed.add(new Plan.NewRoute(
                        courier.id(),
                        courier.version(),
                        added,
                        route,
                        Timetable.of(route, courier.vehicle(), courier.place(), snapshot.now(), travel)));
            }
        }
        return new Plan(changed);
    }

    /** The numbers of a plan, for a comparison. */
    int[] numbers(int courier, Plan.NewRoute route) {
        List<OpenOrder> known = snapshot.orders();
        int[] stops = new int[route.route().stops().size()];
        for (int i = 0; i < stops.length; i++) {
            Stop stop = route.route().stops().get(i);
            int number = -1;
            for (int o = 0; o < open && number < 0; o++) {
                number = known.get(o).order().id() == stop.order().id() ? o : -1;
            }
            for (int each : present[courier]) {
                number = orders.get(each >> 1).id() == stop.order().id() ? each >> 1 : number;
            }
            if (number < 0) {
                throw new IllegalArgumentException(
                        "Order %d is not in the snapshot".formatted(stop.order().id()));
            }
            stops[i] = 2 * number + (stop.kind() == Stop.Kind.DROPOFF ? 1 : 0);
        }
        return stops;
    }
}
