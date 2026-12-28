package dev.kerbline.server.orders;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.OrderState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * An order as it is stored.
 *
 * @param courierId who has it, or had it when it ended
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
        @Nullable String courierId) {

    public long id() {
        return order.id();
    }
}
