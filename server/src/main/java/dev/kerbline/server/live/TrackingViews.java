package dev.kerbline.server.live;

import dev.kerbline.domain.OrderState;
import dev.kerbline.server.dispatch.EstimateView;
import dev.kerbline.server.dispatch.Estimates;
import dev.kerbline.server.live.TrackingView.PlaceView;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Finds out what a recipient may see. */
@Component
class TrackingViews {

    private final OrderStore orders;
    private final Estimates estimates;
    private final Whereabouts whereabouts;
    private final LiveSettings settings;
    private final Clock clock;

    TrackingViews(OrderStore orders, Estimates estimates, Whereabouts whereabouts, LiveSettings settings, Clock clock) {
        this.orders = orders;
        this.estimates = estimates;
        this.whereabouts = whereabouts;
        this.settings = settings;
        this.clock = clock;
    }

    /** Empty if the order was over so long ago that nobody waits for it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Optional<TrackingView> of(long id) {
        OrderRow order = orders.find(id).orElse(null);
        if (order == null || isForgotten(order)) {
            return Optional.empty();
        }
        EstimateView estimate = estimates.of(id).orElseThrow();
        return Optional.of(new TrackingView(
                // Whether somebody is still being asked is not interesting for the recipient.
                order.state() == OrderState.OFFERED ? OrderState.PLACED : order.state(),
                order.pickupName(),
                order.order().dueFrom(),
                order.order().dueUntil(),
                order.state() == OrderState.OFFERED ? null : toTheMinute(estimate.deliveryAt()),
                order.state() != OrderState.OFFERED && estimate.isLate(),
                order.state() == OrderState.PICKED_UP
                        ? whereabouts
                                .lastOf(Objects.requireNonNull(order.courierId()))
                                // Where the courier was before is the way to somebody else.
                                .filter(seen -> !seen.at().isBefore(Objects.requireNonNull(order.pickedUpAt())))
                                .map(seen -> new PlaceView(
                                        seen.place().latitude(), seen.place().longitude(), seen.at()))
                                .orElse(null)
                        : null));
    }

    private boolean isForgotten(OrderRow order) {
        Instant end = order.deliveredAt() != null ? order.deliveredAt() : order.cancelledAt();
        return end != null && end.plus(settings.after()).isBefore(clock.instant());
    }

    private static @Nullable Instant toTheMinute(@Nullable Instant time) {
        return time == null ? null : time.plusSeconds(30).truncatedTo(ChronoUnit.MINUTES);
    }
}
