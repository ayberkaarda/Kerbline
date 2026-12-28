package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Timetable;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** When somebody arrives, and which way they take. */
@RestController
class EstimateController {

    /**
     * What is expected now. It changes with the traffic and with every new order of the courier.
     *
     * @param pickupAt null if nobody has the order yet, or nobody knows where the courier is
     * @param deliveryAt when the recipient gets it. Null as for the pickup, and if the order is cancelled
     * @param isLate whether that is after the end of the promise
     * @param seenAt when the courier was last heard of
     */
    record EstimateView(
            long orderId,
            OrderState state,
            @Nullable Instant pickupAt,
            @Nullable Instant deliveryAt,
            boolean isLate,
            @Nullable Instant seenAt) {}

    /**
     * The way to one stop.
     *
     * @param line pairs of latitude and longitude
     * @param isOnRoads false if it is only the straight line, because a place is not on the map
     */
    record LegView(long orderId, Stop.Kind kind, int seconds, int meters, boolean isOnRoads, List<List<Double>> line) {}

    /**
     * The way of a courier through all stops that are left.
     *
     * @param source where the streets are from. Whoever shows the way has to show this too
     */
    record PathView(String courierId, String source, List<LegView> legs) {}

    private final OrderStore orders;
    private final CourierStore couriers;
    private final RouteStore routes;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final Clock clock;

    EstimateController(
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

    @GetMapping("/v1/orders/{id}/estimate")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EstimateView estimate(@PathVariable long id) {
        OrderRow order = orders.find(id).orElseThrow(() -> ApiException.notFound("order", id));
        Instant pickupAt = order.pickedUpAt();
        Instant deliveryAt = order.deliveredAt();
        Reading seen = null;
        if (order.state() == OrderState.ASSIGNED || order.state() == OrderState.PICKED_UP) {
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

    /** Without any stop left, or if nobody knows where the courier is, there is no way. */
    @GetMapping("/v1/couriers/{id}/path")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PathView path(@PathVariable String id) {
        CourierRow courier = couriers.find(id).orElseThrow(() -> ApiException.notFound("courier", id));
        List<LegView> legs = new ArrayList<>();
        Point place = whereabouts.lastOf(id).map(Reading::place).orElse(null);
        if (place != null) {
            for (Stop stop : routes.of(courier).stops()) {
                TravelTimes.Path path = travel.path(courier.vehicle(), place, stop.place());
                legs.add(new LegView(
                        stop.order().id(),
                        stop.kind(),
                        path.leg().seconds(),
                        path.leg().meters(),
                        path.isOnRoads(),
                        path.line().stream()
                                .map(point -> List.of(point.latitude(), point.longitude()))
                                .toList()));
                place = stop.place();
            }
        }
        return new PathView(id, travel.source(), legs);
    }
}
