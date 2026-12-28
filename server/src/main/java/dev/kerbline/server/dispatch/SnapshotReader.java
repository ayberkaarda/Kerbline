package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import dev.kerbline.server.zones.Zone;
import dev.kerbline.server.zones.ZoneSettings;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private final OfferStore offers;
    private final PlanningSettings settings;
    private final OfferSettings offerSettings;
    private final ZoneSettings zoneSettings;
    private final Clock clock;

    SnapshotReader(
            OrderStore orders,
            CourierStore couriers,
            RouteStore routes,
            Whereabouts whereabouts,
            OfferStore offers,
            PlanningSettings settings,
            OfferSettings offerSettings,
            ZoneSettings zoneSettings,
            Clock clock) {
        this.orders = orders;
        this.couriers = couriers;
        this.routes = routes;
        this.whereabouts = whereabouts;
        this.offers = offers;
        this.settings = settings;
        this.offerSettings = offerSettings;
        this.zoneSettings = zoneSettings;
        this.clock = clock;
    }

    /**
     * One state of the database, for some zones. An order whose promise can still be kept is brought by somebody in its
     * zone or near it. One that has waited in vain may go to anybody.
     *
     * <p>Couriers who were not heard of for too long, or have not answered yet, are not in it.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Snapshot read(Set<String> zones) {
        Instant now = clock.instant();
        List<OrderRow> rows = orders.open(zones, now.plus(settings.horizon()), settings.orders());
        if (rows.isEmpty()) {
            return new Snapshot(now, List.of(), List.of());
        }
        Map<Long, Set<String>> refusals =
                routes.refusals(rows.stream().map(OrderRow::id).toList(), now.minus(offerSettings.pause()));
        List<OpenOrder> open = rows.stream()
                .map(row -> new OpenOrder(row.order(), hasWaited(row, now), refusals.getOrDefault(row.id(), Set.of())))
                .toList();
        Set<String> asked = offers.open().keySet();
        List<Courier> free = located(couriers.onDuty(now).stream()
                .filter(courier -> !asked.contains(courier.id()))
                .toList());
        if (open.stream().noneMatch(OpenOrder::mayBeLate)) {
            List<Zone> near = zones.stream().map(Zone::of).toList();
            free = free.stream()
                    .filter(courier ->
                            near.stream().anyMatch(zone -> zone.metersTo(courier.place()) <= zoneSettings.reach()))
                    .toList();
        }
        return new Snapshot(now, open, free);
    }

    /** All couriers with a fresh place, for a look at what they have already. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Snapshot couriersOnly() {
        Instant now = clock.instant();
        return new Snapshot(now, List.of(), located(couriers.onDuty(now)));
    }

    /** What a dispatcher can choose from. */
    record Choice(OrderRow order, Snapshot snapshot, List<CourierRow> lost) {}

    /**
     * An order that somebody may have already, as if nobody had it.
     *
     * @return the order as the only open one, and couriers on duty whose place nobody knows
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Choice choice(long id) {
        Instant now = clock.instant();
        OrderRow order = orders.find(id).orElseThrow(() -> ApiException.notFound("order", id));
        Set<String> refused =
                routes.refusals(List.of(id), now.minus(offerSettings.pause())).getOrDefault(id, Set.of());
        List<CourierRow> onDuty = couriers.onDuty(now);
        List<Courier> without = located(onDuty).stream()
                .map(courier -> new Courier(
                        courier.id(),
                        courier.version(),
                        courier.vehicle(),
                        courier.place(),
                        courier.shiftEndsAt(),
                        courier.route().without(id)))
                .toList();
        return new Choice(
                order,
                new Snapshot(now, List.of(new OpenOrder(order.order(), false, refused)), without),
                onDuty.stream()
                        .filter(courier -> whereabouts.placeOf(courier.id()).isEmpty())
                        .toList());
    }

    private List<Courier> located(List<CourierRow> rows) {
        Map<String, Point> places = new HashMap<>();
        rows.forEach(row -> whereabouts.placeOf(row.id()).ifPresent(place -> places.put(row.id(), place)));
        List<CourierRow> seen =
                rows.stream().filter(row -> places.containsKey(row.id())).toList();
        Map<String, Route> current = routes.of(seen);
        return seen.stream()
                .map(row -> new Courier(
                        row.id(),
                        row.version(),
                        row.vehicle(),
                        places.get(row.id()),
                        Objects.requireNonNull(row.shiftEndsAt()),
                        current.get(row.id())))
                .toList();
    }

    /** Whether the order was planned in vain for so long that late is better than never. */
    private boolean hasWaited(OrderRow row, Instant now) {
        Instant plannedFrom = row.order().readyAt().minus(settings.horizon());
        Instant since = plannedFrom.isAfter(row.placedAt()) ? plannedFrom : row.placedAt();
        return !now.isBefore(since.plus(settings.patience()));
    }
}
