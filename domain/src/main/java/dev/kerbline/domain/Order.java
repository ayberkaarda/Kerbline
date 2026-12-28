package dev.kerbline.domain;

import java.time.Instant;

/**
 * What planning needs to know about an order.
 *
 * @param size how much of a courier's capacity it takes
 * @param readyAt nobody gets it from the shop before
 * @param dueFrom nobody hands it over before
 * @param dueUntil the promise: it is handed over at this time at the latest
 */
public record Order(
        long id, Point pickup, Point dropoff, int size, Instant readyAt, Instant dueFrom, Instant dueUntil) {

    public Order {
        if (size < 1) {
            throw new IllegalArgumentException("An order takes at least 1 unit");
        }
        if (dueUntil.isBefore(dueFrom) || !dueUntil.isAfter(readyAt)) {
            throw new IllegalArgumentException("The promise ends before it can be kept");
        }
    }
}
