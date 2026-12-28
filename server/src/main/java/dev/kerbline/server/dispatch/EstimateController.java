package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** When somebody arrives, and which way they take. */
@RestController
class EstimateController {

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

    private final Estimates estimates;
    private final CourierStore couriers;
    private final RouteStore routes;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;

    EstimateController(
            Estimates estimates,
            CourierStore couriers,
            RouteStore routes,
            Whereabouts whereabouts,
            TravelTimes travel) {
        this.estimates = estimates;
        this.couriers = couriers;
        this.routes = routes;
        this.whereabouts = whereabouts;
        this.travel = travel;
    }

    @GetMapping("/v1/orders/{id}/estimate")
    EstimateView estimate(@PathVariable long id) {
        return estimates.of(id).orElseThrow(() -> ApiException.notFound("order", id));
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
