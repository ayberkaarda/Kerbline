package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Timetable;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** When orders arrive, from the last place of the courier and all stops before. */
@Component
public class Estimates {

    private final OrderStore orders;
    private final CourierStore couriers;
    private final RouteStore routes;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final Clock clock;

    Estimates(
            OrderStore orders,
            CourierStore couriers,
            RouteStore routes,
            Whereabouts whereabouts,
            TravelTimes travel,
            Clock clock) {
        this.orders = orders;
        this.couriers = couriers;
        this.routes = routes;
        this.whereabouts = whereabouts;
        this.travel = travel;
        this.clock = clock;
    }

    /** Empty if there is no such order. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<EstimateView> of(long id) {
        return orders.find(id).map(this::of);
    }

    private EstimateView of(OrderRow order) {
        long id = order.id();
        Instant pickupAt = order.pickedUpAt();
        Instant deliveryAt = order.deliveredAt();
        Reading seen = null;
        if (!order.state().isOver() && order.state() != OrderState.PLACED) {
            CourierRow courier = couriers.find(order.courierId()).orElseThrow();
            seen = whereabouts.lastOf(courier.id()).orElse(null);
            if (seen != null) {
                Timetable times =
                        Timetable.of(routes.of(courier), courier.vehicle(), seen.place(), clock.instant(), travel);
                pickupAt = begins(times, id, Stop.Kind.PICKUP).orElse(pickupAt);
                deliveryAt = begins(times, id, Stop.Kind.DROPOFF).orElse(null);
            }
        }
        return new EstimateView(
                id,
                order.state(),
                pickupAt,
                deliveryAt,
                deliveryAt != null && deliveryAt.isAfter(order.order().dueUntil()),
                seen == null ? null : seen.at());
    }

    private static Optional<Instant> begins(Timetable times, long order, Stop.Kind kind) {
        return times.entries().stream()
                .filter(entry ->
                        entry.stop().order().id() == order && entry.stop().kind() == kind)
                .map(Timetable.Entry::beginsAt)
                .findFirst();
    }
}
