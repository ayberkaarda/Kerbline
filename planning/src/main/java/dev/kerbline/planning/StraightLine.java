package dev.kerbline.planning;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;

/** Travel times without a map: the straight line, made longer because streets are not straight. */
public final class StraightLine implements TravelTimes {

    /** How much longer a way through a city is than the straight line, on average. */
    static final double DETOUR = 1.35;

    @Override
    public Leg between(Vehicle vehicle, Point from, Point to) {
        double meters = from.metersTo(to) * DETOUR;
        return new Leg((int) Math.ceil(meters / metersPerSecond(vehicle)), (int) Math.round(meters));
    }

    /** With lights and corners, so far below what a vehicle can do. */
    static double metersPerSecond(Vehicle vehicle) {
        return switch (vehicle) {
            case BIKE -> 4.2;
            case SCOOTER -> 6.4;
            case CAR -> 6.9;
        };
    }
}
