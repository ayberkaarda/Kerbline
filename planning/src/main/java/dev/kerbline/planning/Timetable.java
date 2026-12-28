package dev.kerbline.planning;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.TravelTimes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** When a courier is at each stop of a route. */
public record Timetable(List<Entry> entries) {

    /** To park, ring and hand over. */
    public static final Duration AT_A_STOP = Duration.ofMinutes(2);

    /**
     * One stop.
     *
     * @param arrivesAt when the courier is there
     * @param beginsAt later than that if the order is not ready, or the recipient does not expect it yet
     * @param leavesAt when the courier rides on
     */
    public record Entry(Stop stop, TravelTimes.Leg leg, Instant arrivesAt, Instant beginsAt, Instant leavesAt) {

        /** How long the courier stands there for nothing. */
        public Duration waits() {
            return Duration.between(arrivesAt, beginsAt);
        }

        /** What is left until the promise is broken. Negative if it is. Only a drop-off keeps a promise. */
        public Duration spare() {
            return Duration.between(beginsAt, stop.order().dueUntil());
        }

        /** Whether this is a drop-off after the end of the promise. */
        public boolean isLate() {
            return stop.kind() == Stop.Kind.DROPOFF && spare().isNegative();
        }
    }

    public Timetable {
        entries = List.copyOf(entries);
    }

    /** The times of a courier who starts now. */
    public static Timetable of(Route route, Vehicle vehicle, Point start, Instant now, TravelTimes travel) {
        List<Entry> entries = new ArrayList<>(route.stops().size());
        Point place = start;
        Instant at = now;
        for (Stop stop : route.stops()) {
            TravelTimes.Leg leg = travel.between(vehicle, place, stop.place());
            Instant arrives = at.plusSeconds(leg.seconds());
            Instant opens = stop.kind() == Stop.Kind.PICKUP
                    ? stop.order().readyAt()
                    : stop.order().dueFrom();
            Instant begins = arrives.isBefore(opens) ? opens : arrives;
            Instant leaves = begins.plus(AT_A_STOP);
            entries.add(new Entry(stop, leg, arrives, begins, leaves));
            place = stop.place();
            at = leaves;
        }
        return new Timetable(entries);
    }

    /** How late all promises together are broken. */
    public Duration lateness() {
        return entries.stream()
                .filter(Entry::isLate)
                .map(entry -> entry.spare().negated())
                .reduce(Duration.ZERO, Duration::plus);
    }

    /** When the last stop is done, or the given time if there is none. */
    public Instant endsAt(Instant start) {
        return entries.isEmpty() ? start : entries.getLast().leavesAt();
    }
}
