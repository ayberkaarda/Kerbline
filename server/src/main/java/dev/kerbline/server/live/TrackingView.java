package dev.kerbline.server.live;

import dev.kerbline.domain.OrderState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a recipient sees of an order. Nothing about the courier but the place, and that only while the order is on the
 * way to them.
 *
 * @param shop where it is from
 * @param arrivesAt to the minute. Null if nobody can say
 * @param courier null unless the order is on board
 */
record TrackingView(
        OrderState state,
        String shop,
        Instant dueFrom,
        Instant dueUntil,
        @Nullable Instant arrivesAt,
        boolean isLate,
        @Nullable PlaceView courier) {

    /** Where the courier is. */
    record PlaceView(double latitude, double longitude, Instant at) {}
}
