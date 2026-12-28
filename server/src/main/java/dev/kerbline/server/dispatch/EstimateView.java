package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What is expected now. It changes with the traffic and with every new order of the courier.
 *
 * @param pickupAt null if nobody has the order yet, or nobody knows where the courier is
 * @param deliveryAt when the recipient gets it. Null as for the pickup, and if the order is cancelled
 * @param isLate whether that is after the end of the promise
 * @param seenAt when the courier was last heard of
 */
public record EstimateView(
        long orderId,
        OrderState state,
        @Nullable Instant pickupAt,
        @Nullable Instant deliveryAt,
        boolean isLate,
        @Nullable Instant seenAt) {}
