package dev.kerbline.simulator;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Timetable;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;

/** A courier on an invented day, who rides through the stops as well as traffic and kitchens allow. */
final class Rider {

    /** Who is told when a stop is done. */
    interface Listener {

        /** When the kitchen hands the order over. */
        Instant readyAt(long order);

        void done(Rider rider, Stop stop, Instant beganAt);
    }

    private enum Doing {
        NOTHING,
        RIDING,
        STANDING
    }

    private final Day.Worker worker;
    private final TravelTimes travel;
    private final Random random;

    private Route route;
    private long version;
    private Doing doing = Doing.NOTHING;
    private Point place;

    private Stop goal;
    private List<Point> line = List.of();
    private double lineMeters;
    private Instant left = Instant.MIN;
    private Instant arrives = Instant.MIN;
    private Instant begins = Instant.MIN;

    private double meters;
    private Duration waited = Duration.ZERO;

    Rider(Day.Worker worker, TravelTimes travel, long seed) {
        this.worker = worker;
        this.travel = travel;
        this.random = new Random(seed);
        this.route = Route.empty(worker.capacity());
        this.place = worker.startsAt();
    }

    Day.Worker worker() {
        return worker;
    }

    Route route() {
        return route;
    }

    long version() {
        return version;
    }

    Point place() {
        return place;
    }

    /** Whether the courier is at the counter for this order already. */
    boolean isWaitingFor(long order) {
        return doing == Doing.STANDING && goal.order().id() == order;
    }

    double meters() {
        return meters;
    }

    Duration waited() {
        return waited;
    }

    /** New stops. Whoever stands at a door finishes there first. */
    void change(Route next, Instant now) {
        route = next;
        version++;
        boolean isGoalGone = next.stops().isEmpty() || !next.stops().getFirst().equals(goal);
        if (doing == Doing.RIDING && isGoalGone) {
            meters += lineMeters * share(now);
            doing = Doing.NOTHING;
        }
    }

    /** Lives until the given moment. */
    void goOn(Instant from, Instant now, Listener listener) {
        Instant at = from;
        while (true) {
            switch (doing) {
                case NOTHING -> {
                    if (route.stops().isEmpty()) {
                        return;
                    }
                    ride(at);
                }
                case RIDING -> {
                    if (arrives.isAfter(now)) {
                        place = along(line, share(now));
                        return;
                    }
                    meters += lineMeters;
                    place = goal.place();
                    Instant opens = goal.kind() == Stop.Kind.PICKUP
                            ? listener.readyAt(goal.order().id())
                            : goal.order().dueFrom();
                    begins = opens.isAfter(arrives) ? opens : arrives;
                    waited = waited.plus(Duration.between(arrives, begins));
                    doing = Doing.STANDING;
                }
                case STANDING -> {
                    Instant leaves = begins.plus(Timetable.AT_A_STOP);
                    if (leaves.isAfter(now)) {
                        return;
                    }
                    Stop done = goal;
                    doing = Doing.NOTHING;
                    at = leaves;
                    try {
                        route = done.kind() == Stop.Kind.PICKUP
                                ? route.afterPickup(done.order().id())
                                : route.without(done.order().id());
                    } catch (Route.ImpossibleRoute _) {
                        // The plan has changed meanwhile, and something else has to be fetched first.
                        continue;
                    }
                    version++;
                    listener.done(this, done, begins);
                }
            }
        }
    }

    private void ride(Instant now) {
        goal = route.stops().getFirst();
        TravelTimes.Path path = travel.path(worker.vehicle(), place, goal.place());
        line = path.line();
        lineMeters = path.leg().meters();
        // Traffic, lights and luck. The planner does not know it.
        double luck = Math.clamp(Math.exp(random.nextGaussian() * 0.18 + 0.04), 0.7, 2.2);
        left = now;
        arrives = now.plusMillis(Math.round(path.leg().seconds() * 1000 * luck));
        doing = Doing.RIDING;
    }

    private double share(Instant now) {
        long all = Duration.between(left, arrives).toMillis();
        return all == 0 ? 1 : Math.clamp((double) Duration.between(left, now).toMillis() / all, 0, 1);
    }

    /** The place after a share of the way. */
    static Point along(List<Point> line, double share) {
        double length = 0;
        for (int i = 1; i < line.size(); i++) {
            length += line.get(i - 1).metersTo(line.get(i));
        }
        double left = length * share;
        for (int i = 1; i < line.size(); i++) {
            Point a = line.get(i - 1);
            Point b = line.get(i);
            double piece = a.metersTo(b);
            if (left <= piece && piece > 0) {
                double part = left / piece;
                return new Point(
                        a.latitude() + part * (b.latitude() - a.latitude()),
                        a.longitude() + part * (b.longitude() - a.longitude()));
            }
            left -= piece;
        }
        return line.getLast();
    }
}
