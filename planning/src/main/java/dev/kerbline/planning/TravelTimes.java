package dev.kerbline.planning;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;

/** How long somebody rides from one place to another. */
public interface TravelTimes {

    /** A ride without a stop. */
    record Leg(int seconds, int meters) {}

    Leg between(Vehicle vehicle, Point from, Point to);
}
