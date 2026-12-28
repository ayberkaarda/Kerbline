package dev.kerbline.geo;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import java.util.List;

/** How long somebody rides from one place to another. */
public interface TravelTimes {

    /** A ride without a stop. */
    record Leg(int seconds, int meters) {}

    /**
     * A way to draw.
     *
     * @param isOnRoads false if it is only the straight line, because nobody knows the streets there
     */
    record Path(Leg leg, List<Point> line, boolean isOnRoads) {

        public Path {
            line = List.copyOf(line);
        }
    }

    Leg between(Vehicle vehicle, Point from, Point to);

    /** The way itself. */
    default Path path(Vehicle vehicle, Point from, Point to) {
        return new Path(between(vehicle, from, to), List.of(from, to), false);
    }

    /** Where the streets are from, or nothing without a map. Whoever shows a path has to show this too. */
    default String source() {
        return "";
    }
}
