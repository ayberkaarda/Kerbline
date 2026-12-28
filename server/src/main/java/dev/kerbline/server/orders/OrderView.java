package dev.kerbline.server.orders;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Point;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * An order as the API shows it.
 *
 * @param courierId who has it, is asked whether they want it, or who delivered it
 * @param pinned whether only a dispatcher may take it away from the courier
 * @param previous who had it before, if anybody did
 */
public record OrderView(
        long id,
        String reference,
        OrderState state,
        PlaceView pickup,
        PlaceView dropoff,
        int size,
        Instant readyAt,
        Instant dueFrom,
        Instant dueUntil,
        Instant placedAt,
        @Nullable String courierId,
        boolean pinned,
        OrderRow.@Nullable Previous previous,
        @Nullable Instant pickedUpAt,
        @Nullable Instant deliveredAt,
        @Nullable Instant cancelledAt) {

    public record PlaceView(String name, double latitude, double longitude) {

        static PlaceView of(String name, Point point) {
            return new PlaceView(name, point.latitude(), point.longitude());
        }
    }

    public static OrderView of(OrderRow row) {
        return new OrderView(
                row.id(),
                row.reference(),
                row.state(),
                PlaceView.of(row.pickupName(), row.order().pickup()),
                PlaceView.of(row.dropoffName(), row.order().dropoff()),
                row.order().size(),
                row.order().readyAt(),
                row.order().dueFrom(),
                row.order().dueUntil(),
                row.placedAt(),
                row.courierId(),
                row.pinned(),
                row.previous(),
                row.pickedUpAt(),
                row.deliveredAt(),
                row.cancelledAt());
    }
}
