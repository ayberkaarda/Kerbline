package dev.kerbline.server.orders;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.OrderState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * An order as it is stored.
 *
 * @param courierId who has it, or had it when it ended
 * @param pinned whether only a dispatcher may take it away from the courier
 */
public record OrderRow(
        Order order,
        String reference,
        OrderState state,
        String pickupName,
        String dropoffName,
        Instant placedAt,
        @Nullable Instant pickedUpAt,
        @Nullable Instant deliveredAt,
        @Nullable Instant cancelledAt,
        @Nullable String courierId,
        boolean pinned,
        @Nullable Previous previous) {

    /** Who had the order last before now, and why not any more. */
    public record Previous(String courierId, String ending, Instant endedAt) {}

    public long id() {
        return order.id();
    }
}
