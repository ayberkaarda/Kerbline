package dev.kerbline.planning;

import dev.kerbline.geo.TravelTimes;

/** A way to give orders to couriers. */
public interface Strategy {

    /** For people and settings, for example {@code nearest}. */
    String name();

    /**
     * Finds couriers for as many open orders as possible.
     *
     * @param budget when it is used up, the best plan so far is returned. It is always one that can be ridden
     */
    Plan plan(Snapshot snapshot, TravelTimes travel, Budget budget);
}
