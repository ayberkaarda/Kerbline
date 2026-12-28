package dev.kerbline.planning;

import dev.kerbline.geo.TravelTimes;

/** A way to give orders to couriers. */
public interface Strategy {

    /** For people and settings, for example {@code nearest}. */
    String name();

    Plan plan(Snapshot snapshot, TravelTimes travel);
}
