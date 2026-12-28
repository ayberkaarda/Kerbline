package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Route;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the world for a planning round. */
@Component
class SnapshotReader {

    private final OrderStore orders;
    private final CourierStore couriers;
    private final RouteStore routes;
    private final Whereabouts whereabouts;
    private final PlanningSettings settings;
    private final Clock clock;

    SnapshotReader(
            OrderStore orders,
            CourierStore couriers,
            RouteStore routes,
            Whereabouts whereabouts,
            PlanningSettings settings,
            Clock clock) {
        this.orders = orders;
        this.couriers = couriers;
        this.routes = routes;
        this.whereabouts = whereabouts;
        this.settings = settings;
        this.clock = clock;
    }

    /** One state of the database. Couriers who were not heard of for too long are not in it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Snapshot read() {
        Instant now = clock.instant();
        List<OpenOrder> open = orders.open(now.plus(settings.horizon()), settings.orders()).stream()
                .map(row -> new OpenOrder(row.order(), hasWaited(row, now)))
                .toList();
        if (open.isEmpty()) {
            return new Snapshot(now, List.of(), List.of());
        }
        List<CourierRow> onDuty = couriers.onDuty(now).stream()
                .filter(courier -> whereabouts.placeOf(courier.id()).isPresent())
                .toList();
        Map<String, Route> current = routes.of(onDuty);
        return new Snapshot(
                now,
                open,
                onDuty.stream()
                        .flatMap(courier -> whereabouts
                                .placeOf(courier.id())
                                .map(place -> new Courier(
                                        courier.id(),
                                        courier.version(),
                                        courier.vehicle(),
                                        place,
                                        courier.shiftEndsAt(),
                                        current.get(courier.id())))
                                .stream())
                        .toList());
    }

    /** Whether the order was planned in vain for so long that late is better than never. */
    private boolean hasWaited(OrderRow row, Instant now) {
        Instant plannedFrom = row.order().readyAt().minus(settings.horizon());
        Instant since = plannedFrom.isAfter(row.placedAt()) ? plannedFrom : row.placedAt();
        return !now.isBefore(since.plus(settings.patience()));
    }
}
