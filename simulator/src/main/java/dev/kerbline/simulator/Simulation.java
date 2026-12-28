package dev.kerbline.simulator;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Budget;
import dev.kerbline.planning.Plan;
import dev.kerbline.planning.Rescue;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import dev.kerbline.planning.Strategy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Plays a day with one strategy. Time jumps from round to round, so ten hours take seconds. The planner knows only
 * what the real one knows: the places of couriers with a signal, and what kitchens promise.
 */
final class Simulation implements Rider.Listener {

    private static final Duration ROUND = Duration.ofSeconds(20);
    private static final Duration HORIZON = Duration.ofMinutes(30);
    private static final Duration PATIENCE = Duration.ofMinutes(3);

    /** How often a courier does not want an order, in percent. */
    private static final int REJECTIONS = 5;

    /** Nobody is asked again so soon for an order that they did not want or could not bring. */
    private static final Duration PAUSE = Duration.ofMinutes(10);

    private static final Duration BEHIND = Duration.ofMinutes(2);

    private static final class Progress {
        private final Map<String, Instant> refusals = new HashMap<>();
        private final Day.Request request;
        private OrderState state = OrderState.PLACED;
        private Instant deliveredAt = Instant.MAX;

        private Progress(Day.Request request) {
            this.request = request;
        }
    }

    private final Day day;
    private final Strategy strategy;
    private final TravelTimes travel;
    private final int iterations;
    private final boolean isHelped;
    private final Map<Long, Progress> orders = new HashMap<>();
    private final Map<String, Rider> riders = new HashMap<>();
    private final List<Double> planningMillis = new ArrayList<>();
    private int moved;

    /** @param isHelped whether orders go to somebody else when their courier has fallen behind */
    Simulation(Day day, Strategy strategy, TravelTimes travel, int iterations, boolean isHelped) {
        this.day = day;
        this.strategy = strategy;
        this.travel = travel;
        this.iterations = iterations;
        this.isHelped = isHelped;
        day.requests().forEach(request -> orders.put(request.order().id(), new Progress(request)));
        for (int i = 0; i < day.workers().size(); i++) {
            Day.Worker worker = day.workers().get(i);
            riders.put(worker.id(), new Rider(worker, travel, day.begins().getEpochSecond() + i));
        }
    }

    @Override
    public Instant readyAt(long order) {
        return orders.get(order).request.reallyReadyAt();
    }

    @Override
    public void done(Rider rider, Stop stop, Instant beganAt) {
        Progress order = orders.get(stop.order().id());
        OrderState next = stop.kind() == Stop.Kind.PICKUP ? OrderState.PICKED_UP : OrderState.DELIVERED;
        if (!order.state.canBecome(next)) {
            throw new IllegalStateException(
                    "Order %d is %s".formatted(stop.order().id(), order.state));
        }
        order.state = next;
        if (next == OrderState.DELIVERED) {
            order.deliveredAt = beganAt;
        }
    }

    Result run() {
        // Two hours more, so that everybody can finish.
        Instant end = day.begins().plus(Day.LENGTH).plus(Duration.ofHours(2));
        Instant before = day.begins();
        for (Instant now = day.begins(); now.isBefore(end); now = now.plus(ROUND)) {
            for (Day.Worker worker : day.workers()) {
                riders.get(worker.id()).goOn(before, now, this);
            }
            if (isHelped) {
                helpThoseBehind(now);
            }
            plan(now);
            before = now;
        }
        return result();
    }

    private void plan(Instant now) {
        List<OpenOrder> open = day.requests().stream()
                .filter(request -> !request.placedAt().isAfter(now)
                        && !request.order().readyAt().isAfter(now.plus(HORIZON))
                        && orders.get(request.order().id()).state == OrderState.PLACED)
                .map(request -> new OpenOrder(
                        request.order(),
                        !now.isBefore(request.placedAt().plus(PATIENCE)),
                        refusals(request.order().id(), now)))
                .toList();
        List<Courier> couriers = couriers(now);
        if (open.isEmpty() || couriers.isEmpty()) {
            return;
        }
        Snapshot snapshot = new Snapshot(now, open, couriers);
        long start = System.nanoTime();
        Plan plan = strategy.plan(snapshot, travel, Budget.of(1, iterations));
        planningMillis.add((System.nanoTime() - start) / 1e6);
        for (Plan.NewRoute route : plan.routes()) {
            if (isRejected(route)) {
                route.orders().forEach(order -> orders.get(order).refusals.put(route.courierId(), now));
                continue;
            }
            riders.get(route.courierId()).change(route.route(), now);
            route.orders().forEach(order -> orders.get(order).state = OrderState.ASSIGNED);
        }
    }

    /** A courier says the same about an order on every such day, whichever strategy asks. */
    private boolean isRejected(Plan.NewRoute route) {
        return route.orders().stream()
                .anyMatch(order -> new Random(31 * (31 * day.begins().getEpochSecond() + order)
                                        + route.courierId().hashCode())
                                .nextInt(100)
                        < REJECTIONS);
    }

    private Set<String> refusals(long order, Instant now) {
        return orders.get(order).refusals.entrySet().stream()
                .filter(refusal -> refusal.getValue().plus(PAUSE).isAfter(now))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private void helpThoseBehind(Instant now) {
        Set<Long> movable = riders.values().stream()
                .flatMap(rider -> rider.route().stops().stream()
                        .filter(stop -> stop.kind() == Stop.Kind.PICKUP)
                        .map(stop -> stop.order().id())
                        .filter(order -> !rider.isWaitingFor(order)))
                .collect(Collectors.toSet());
        if (movable.isEmpty()) {
            return;
        }
        Snapshot snapshot = new Snapshot(now, List.of(), couriers(now));
        Map<Long, Set<String>> refusals =
                movable.stream().collect(Collectors.toMap(order -> order, order -> refusals(order, now)));
        for (Rescue.Behind behind :
                Rescue.find(snapshot, movable, refusals, BEHIND, travel, Budget.of(1, iterations))) {
            Progress order = orders.get(behind.order());
            Rider rider = riders.get(behind.courierId());
            rider.change(rider.route().without(behind.order()), now);
            order.state = OrderState.PLACED;
            order.refusals.put(behind.courierId(), now);
            moved++;
        }
    }

    private List<Courier> couriers(Instant now) {
        return day.workers().stream()
                .filter(worker -> !now.isBefore(worker.shiftBegins())
                        && now.isBefore(worker.shiftEnds())
                        && !worker.isSilent(now))
                .map(worker -> {
                    Rider rider = riders.get(worker.id());
                    return new Courier(
                            worker.id(),
                            rider.version(),
                            worker.vehicle(),
                            rider.place(),
                            worker.shiftEnds(),
                            rider.route());
                })
                .toList();
    }

    private Result result() {
        int inTime = 0;
        int late = 0;
        int never = 0;
        double lateMinutes = 0;
        for (Progress order : orders.values()) {
            Instant due = order.request.order().dueUntil();
            if (order.state != OrderState.DELIVERED) {
                never++;
            } else if (order.deliveredAt.isAfter(due)) {
                late++;
                lateMinutes += Duration.between(due, order.deliveredAt).toMillis() / 60_000.0;
            } else {
                inTime++;
            }
        }
        double meters = 0;
        double waited = 0;
        for (Day.Worker worker : day.workers()) {
            Rider rider = riders.get(worker.id());
            meters += rider.meters();
            waited += rider.waited().toMillis() / 60_000.0;
        }
        return new Result(inTime, late, never, lateMinutes, meters, waited, moved, planningMillis);
    }
}
