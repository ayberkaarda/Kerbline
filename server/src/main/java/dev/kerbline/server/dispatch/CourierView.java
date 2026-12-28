package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Stop;
import dev.kerbline.domain.Vehicle;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A courier now.
 *
 * @param onBoard units
 * @param offer what the courier has not answered yet. Its stops are among the others already
 */
public record CourierView(
        String id,
        Vehicle vehicle,
        int capacity,
        int onBoard,
        boolean onDuty,
        @Nullable Instant shiftEndsAt,
        @Nullable PositionView position,
        @Nullable CourierOfferView offer,
        List<StopView> stops) {

    /**
     * The last place.
     *
     * @param fresh whether it is new enough to plan with
     */
    public record PositionView(double latitude, double longitude, Instant at, boolean fresh) {}

    /** A question to the courier. */
    public record CourierOfferView(long id, Instant expiresAt, List<Long> orderIds) {}

    /**
     * A stop that is still to be made.
     *
     * @param arrivesAt null if nobody knows where the courier is
     * @param beginsAt later than the arrival if the courier has to wait there
     * @param dueUntil the end of the promise. Null at a pickup, which has none
     */
    public record StopView(
            long orderId,
            Stop.Kind kind,
            String name,
            double latitude,
            double longitude,
            int loadAfter,
            @Nullable Instant arrivesAt,
            @Nullable Instant beginsAt,
            @Nullable Instant dueUntil) {}
}
