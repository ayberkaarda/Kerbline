package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Timetable;
import dev.kerbline.server.dispatch.CourierView.CourierOfferView;
import dev.kerbline.server.dispatch.CourierView.PositionView;
import dev.kerbline.server.dispatch.CourierView.StopView;
import dev.kerbline.server.dispatch.OfferStore.OfferRow;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Puts together what people want to know about couriers: what is stored, where they are and when they arrive. */
@Component
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CourierViews {

    private final CourierStore couriers;
    private final RouteStore routes;
    private final OfferStore offers;
    private final OrderStore orders;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final Clock clock;

    CourierViews(
            CourierStore couriers,
            RouteStore routes,
            OfferStore offers,
            OrderStore orders,
            Whereabouts whereabouts,
            TravelTimes travel,
            Clock clock) {
        this.couriers = couriers;
        this.routes = routes;
        this.offers = offers;
        this.orders = orders;
        this.whereabouts = whereabouts;
        this.travel = travel;
        this.clock = clock;
    }

    public CourierView of(String id) {
        CourierRow row = couriers.find(id).orElseThrow(() -> ApiException.notFound("courier", id));
        return views(List.of(row)).getFirst();
    }

    public List<CourierView> all() {
        return views(couriers.list());
    }

    /** Those of them that exist. */
    public List<CourierView> of(Collection<String> ids) {
        return views(couriers.find(ids));
    }

    /** The ones who work now, and those who have not finished yet. */
    public List<CourierView> working() {
        return all().stream()
                .filter(courier -> courier.onDuty() || !courier.stops().isEmpty())
                .toList();
    }

    private List<CourierView> views(List<CourierRow> rows) {
        Map<String, Route> current = routes.of(rows);
        Map<String, OfferRow> open = offers.open();
        Map<Long, OrderRow> names = orders
                .onRoutes(rows.stream().map(CourierRow::id).toList())
                .stream()
                .collect(Collectors.toMap(OrderRow::id, Function.identity()));
        Instant now = clock.instant();
        return rows.stream()
                .map(row -> view(row, current.get(row.id()), open.get(row.id()), names, now))
                .toList();
    }

    private CourierView view(
            CourierRow row, Route route, @Nullable OfferRow offer, Map<Long, OrderRow> names, Instant now) {
        Reading last = whereabouts.lastOf(row.id()).orElse(null);
        Timetable times = last == null ? null : Timetable.of(route, row.vehicle(), last.place(), now, travel);
        List<Integer> loads = route.loads();
        List<StopView> stops = new ArrayList<>();
        for (int i = 0; i < route.stops().size(); i++) {
            Stop stop = route.stops().get(i);
            OrderRow order = names.get(stop.order().id());
            Timetable.Entry entry = times == null ? null : times.entries().get(i);
            boolean isPickup = stop.kind() == Stop.Kind.PICKUP;
            stops.add(new StopView(
                    stop.order().id(),
                    stop.kind(),
                    isPickup ? order.pickupName() : order.dropoffName(),
                    stop.place().latitude(),
                    stop.place().longitude(),
                    loads.get(i),
                    entry == null ? null : entry.arrivesAt(),
                    entry == null ? null : entry.beginsAt(),
                    isPickup ? null : stop.order().dueUntil()));
        }
        return new CourierView(
                row.id(),
                row.vehicle(),
                row.capacity(),
                route.onBoard(),
                row.shiftEndsAt() != null && row.shiftEndsAt().isAfter(now),
                row.shiftEndsAt(),
                last == null
                        ? null
                        : new PositionView(
                                last.place().latitude(),
                                last.place().longitude(),
                                last.at(),
                                whereabouts.placeOf(row.id()).isPresent()),
                offer == null ? null : new CourierOfferView(offer.id(), offer.expiresAt(), offer.orders()),
                stops);
    }
}
