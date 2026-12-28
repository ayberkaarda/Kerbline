package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Candidate;
import dev.kerbline.planning.Plan;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.server.dispatch.InterventionStore.Action;
import dev.kerbline.server.dispatch.OfferStore.Answer;
import dev.kerbline.server.dispatch.OfferStore.OfferRow;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import dev.kerbline.server.zones.Leases;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Everything that changes who has an order or what a courier does next. Each change locks couriers first, by ID, and
 * orders after them, by number, so two changes never wait for each other.
 */
@Service
class DispatchService {

    private final CourierStore couriers;
    private final RouteStore routes;
    private final OfferStore offers;
    private final InterventionStore interventions;
    private final OrderStore orders;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final Leases leases;
    private final OfferSettings settings;
    private final Clock clock;

    DispatchService(
            CourierStore couriers,
            RouteStore routes,
            OfferStore offers,
            InterventionStore interventions,
            OrderStore orders,
            Whereabouts whereabouts,
            TravelTimes travel,
            Leases leases,
            OfferSettings settings,
            Clock clock) {
        this.couriers = couriers;
        this.routes = routes;
        this.offers = offers;
        this.interventions = interventions;
        this.orders = orders;
        this.whereabouts = whereabouts;
        this.travel = travel;
        this.leases = leases;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Asks a courier whether they take what a planning round came to. Until the answer the orders are reserved. Orders
     * that somebody else has by now, or that were cancelled, are left out. If the courier has changed, nobody is asked.
     *
     * @param candidates who was compared for each order, as JSON
     * @param held the zones of the planner when it began. Orders of a zone that it has lost since then are left out
     * @return the orders of the offer
     */
    @Transactional
    List<Long> offer(Plan.NewRoute plan, String madeBy, Map<Long, String> candidates, Leases.Held held) {
        if (couriers.change(plan.courierId(), plan.version(), clock.instant()).isEmpty()) {
            return List.of();
        }
        Set<Long> kept = leases.keep(plan.orders(), held);
        Route route = plan.route();
        List<Long> offered = new ArrayList<>();
        for (long order : plan.orders().stream().sorted().toList()) {
            if (kept.contains(order) && orders.change(order, OrderState.PLACED, OrderState.OFFERED)) {
                offered.add(order);
            } else {
                route = route.without(order);
            }
        }
        if (offered.isEmpty()) {
            nothingHasChanged();
            return List.of();
        }
        long offer = offers.add(plan.courierId(), settings.timeout());
        for (long order : offered) {
            routes.assign(order, plan.courierId(), madeBy, offer, false, candidates.get(order));
        }
        routes.replace(plan.courierId(), route);
        return List.copyOf(offered);
    }

    /**
     * The courier takes all orders of the offer. The same answer again changes nothing.
     *
     * @return whether this is the first answer
     */
    @Transactional
    boolean accept(long id, String courier) {
        OfferRow offer = answerable(id, courier, Answer.ACCEPTED);
        if (offer.answer() == Answer.ACCEPTED) {
            nothingHasChanged();
            return false;
        }
        offer.orders().forEach(order -> move(order, OrderState.OFFERED, OrderState.ASSIGNED));
        offers.close(id, Answer.ACCEPTED);
        return true;
    }

    /**
     * The courier takes none of them. They go to somebody else.
     *
     * @return the orders that came back, or none if this is not the first answer
     */
    @Transactional
    List<Long> reject(long id, String courier, @Nullable String note) {
        OfferRow offer = answerable(id, courier, Answer.REJECTED);
        if (offer.answer() != null) {
            nothingHasChanged();
            return List.of();
        }
        takeBack(couriers.find(courier).orElseThrow(), offer.orders(), Ending.REJECTED, note);
        offers.close(id, Answer.REJECTED);
        return offer.orders();
    }

    /** Locks the courier and finds the offer, open or with the same answer already. */
    private OfferRow answerable(long id, String courier, Answer answer) {
        courier(couriers.change(courier), courier);
        OfferRow offer = offers.find(id)
                .filter(found -> found.courierId().equals(courier))
                .orElseThrow(() -> ApiException.notFound("offer", id));
        if (offer.isOver() || (offer.answer() != null && offer.answer() != answer)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "offer_closed",
                    "Offer %d is %s.".formatted(id, offer.answer() == null ? Answer.EXPIRED : offer.answer()));
        }
        return offer;
    }

    /** Nobody has answered in time. */
    @Transactional
    void expire(OfferRow seen) {
        CourierRow row = couriers.change(seen.courierId()).orElseThrow();
        offers.openOf(seen.courierId())
                .filter(offer -> offer.id() == seen.id())
                .ifPresentOrElse(
                        offer -> {
                            takeBack(row, offer.orders(), Ending.EXPIRED, null);
                            offers.close(offer.id(), Answer.EXPIRED);
                        },
                        DispatchService::nothingHasChanged);
    }

    /** Not even the version of the courier, so a plan or a dispatcher who knows the present one is still right. */
    private static void nothingHasChanged() {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
    }

    /**
     * Takes orders away from a courier, because the plan does not work any more. What is on board stays there.
     *
     * @param version if the courier has changed since then, nothing happens
     * @return whether the orders are free now
     */
    @Transactional
    boolean release(String courier, long version, Collection<Long> given, Ending ending) {
        CourierRow row = couriers.change(courier).orElseThrow();
        if (row.version() != version + 1) {
            nothingHasChanged();
            return false;
        }
        takeBack(row, given, ending, null);
        offers.closeIfEmpty(courier);
        return true;
    }

    /** The courier cannot do it after all. */
    @Transactional
    void giveBack(long order, String courier, @Nullable String note) {
        CourierRow row = courier(couriers.change(courier), courier);
        OrderState state = state(order, courier);
        if (state != OrderState.ASSIGNED) {
            throw refused(order, state, OrderState.PLACED);
        }
        takeBack(row, List.of(order), Ending.GIVEN_BACK, note);
    }

    private void takeBack(CourierRow row, Collection<Long> given, Ending ending, @Nullable String note) {
        Route route = routes.of(row);
        for (long order : given.stream().sorted().toList()) {
            move(order, orders.lock(order).orElseThrow(), OrderState.PLACED);
            routes.end(order, ending, note);
            route = route.without(order);
        }
        routes.replace(row.id(), route);
    }

    /** The courier has the order on board. The same report again changes nothing. */
    @Transactional
    void pickedUp(long order, String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        if (state(order, courier) == OrderState.PICKED_UP) {
            nothingHasChanged();
            return;
        }
        Route after;
        try {
            after = routes.of(row).afterPickup(order);
        } catch (Route.ImpossibleRoute e) {
            throw doesNotFit(courier, order);
        }
        move(order, OrderState.ASSIGNED, OrderState.PICKED_UP);
        routes.replace(courier, after);
    }

    /**
     * The recipient has the order. The same report again changes nothing.
     *
     * @return whether this is the first report
     */
    @Transactional
    boolean delivered(long order, String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        if (state(order, courier) == OrderState.DELIVERED) {
            nothingHasChanged();
            return false;
        }
        Route after = routes.of(row).without(order);
        move(order, OrderState.PICKED_UP, OrderState.DELIVERED);
        routes.end(order, Ending.DELIVERED, null);
        routes.replace(courier, after);
        return true;
    }

    /**
     * The shop takes the order back, which is possible until a courier has it on board.
     *
     * @param reason stored if there is one, but only the first time
     * @return false if somebody else got the order in this moment. Then nothing is changed, and the caller asks again
     */
    @Transactional
    boolean cancel(long order, @Nullable String reason, String madeBy) {
        Held held = hold(order, null);
        if (held == null) {
            return false;
        }
        if (held.state() == OrderState.CANCELLED) {
            return true;
        }
        move(order, held.state(), OrderState.CANCELLED);
        if (held.from() != null) {
            Route after = routes.of(held.from()).without(order);
            routes.end(order, Ending.CANCELLED, null);
            routes.replace(held.from().id(), after);
            offers.closeIfEmpty(held.from().id());
        }
        if (reason != null) {
            interventions.add(order, held.from() == null ? null : held.from().id(), Action.CANCEL, reason, madeBy);
        }
        return true;
    }

    /**
     * An order that nobody else can change now.
     *
     * @param from who has it
     * @param to somebody else who was locked too
     */
    private record Held(
            OrderState state,
            @Nullable CourierRow from,
            @Nullable CourierRow to) {}

    /**
     * Locks the courier of an order, perhaps another one, and the order. The couriers have to be locked before the
     * order, but only the order knows who has it.
     *
     * @return null if somebody else got it in this moment
     */
    private @Nullable Held hold(long order, @Nullable String to) {
        String from = routes.courierOf(order).orElse(null);
        Map<String, CourierRow> rows = new TreeMap<>();
        for (String id :
                Stream.of(from, to).filter(Objects::nonNull).sorted().distinct().toList()) {
            rows.put(id, courier(couriers.change(id), id));
        }
        OrderState state = orders.lock(order).orElseThrow(() -> ApiException.notFound("order", order));
        if (!Objects.equals(from, routes.courierOf(order).orElse(null))) {
            nothingHasChanged();
            return null;
        }
        return new Held(state, from == null ? null : rows.get(from), to == null ? null : rows.get(to));
    }

    /**
     * A dispatcher gives an order to a courier, who is not asked.
     *
     * @param version what the dispatcher saw of the courier. If that has changed since then, nothing happens
     * @return false if somebody else got the order in this moment. Then nothing is changed, and the caller asks again
     */
    @Transactional
    boolean assign(long order, String courier, @Nullable Long version, boolean pin, String reason, String madeBy) {
        Held held = hold(order, courier);
        if (held == null) {
            return false;
        }
        CourierRow to = Objects.requireNonNull(held.to());
        if (version != null && to.version() != version + 1) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "changed", "The plan of courier %s has changed.".formatted(courier));
        }
        if (to.shiftEndsAt() == null || !to.shiftEndsAt().isAfter(clock.instant())) {
            throw new ApiException(HttpStatus.CONFLICT, "off_duty", "Courier %s is not on duty.".formatted(courier));
        }
        boolean isWaiting = held.state() == OrderState.PLACED
                || held.state() == OrderState.OFFERED
                || held.state() == OrderState.ASSIGNED;
        if (!isWaiting) {
            throw refused(order, held.state(), OrderState.ASSIGNED);
        }
        if (held.from() != null) {
            takeBack(held.from(), List.of(order), Ending.UNASSIGNED, null);
            offers.closeIfEmpty(held.from().id());
        }
        Route route = best(to, orders.find(order).orElseThrow());
        move(order, OrderState.PLACED, OrderState.ASSIGNED);
        routes.assign(order, courier, madeBy, null, pin, null);
        routes.replace(courier, route);
        interventions.add(order, courier, Action.ASSIGN, reason, madeBy);
        if (pin) {
            interventions.add(order, courier, Action.PIN, reason, madeBy);
        }
        return true;
    }

    /** The best place in the route, even if a promise is broken. The dispatcher has seen that. */
    private Route best(CourierRow courier, OrderRow order) {
        Route route = routes.of(courier);
        if (order.order().size() > courier.capacity()) {
            throw doesNotFit(courier.id(), order.id());
        }
        Reading last = whereabouts.lastOf(courier.id()).orElse(null);
        if (last == null) {
            return route.with(order.order());
        }
        Snapshot snapshot = new Snapshot(
                clock.instant(),
                List.of(new Snapshot.OpenOrder(order.order(), true)),
                List.of(new Snapshot.Courier(
                        courier.id(),
                        courier.version(),
                        courier.vehicle(),
                        last.place(),
                        Objects.requireNonNull(courier.shiftEndsAt()),
                        route)));
        return Candidate.forFirst(snapshot, travel).getFirst().route().orElseThrow();
    }

    /**
     * A dispatcher takes an order away from its courier.
     *
     * @param seen who had it when the dispatcher looked. If that is somebody else now, nothing happens
     * @return false if somebody else got the order in this moment
     */
    @Transactional
    boolean unassign(long order, @Nullable String seen, String reason, String madeBy) {
        Held held = hold(order, null);
        if (held == null) {
            return false;
        }
        stillWith(seen, order, held);
        if (held.from() == null || held.state() == OrderState.PICKED_UP) {
            throw refused(order, held.state(), OrderState.PLACED);
        }
        takeBack(held.from(), List.of(order), Ending.UNASSIGNED, null);
        offers.closeIfEmpty(held.from().id());
        interventions.add(order, held.from().id(), Action.UNASSIGN, reason, madeBy);
        return true;
    }

    /**
     * A dispatcher decides that an order stays with its courier, or that it need not any more.
     *
     * @param seen who had it when the dispatcher looked. If that is somebody else now, nothing happens
     * @return false if somebody else got the order in this moment
     */
    @Transactional
    boolean pin(long order, @Nullable String seen, boolean pinned, String reason, String madeBy) {
        Held held = hold(order, null);
        if (held == null) {
            return false;
        }
        stillWith(seen, order, held);
        if (held.state() != OrderState.ASSIGNED || held.from() == null) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "wrong_state", "Order %d is %s.".formatted(order, held.state()));
        }
        routes.pin(order, pinned);
        interventions.add(order, held.from().id(), pinned ? Action.PIN : Action.UNPIN, reason, madeBy);
        return true;
    }

    private static void stillWith(@Nullable String seen, long order, Held held) {
        if (seen != null && held.from() != null && !seen.equals(held.from().id())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "changed",
                    "Courier %s does not have order %d any more.".formatted(seen, order));
        }
    }

    @Transactional
    void startShift(String courier, Instant endsAt) {
        courier(couriers.change(courier), courier);
        couriers.setShift(courier, endsAt);
    }

    /**
     * What the courier has not fetched yet goes back to the ones without a courier.
     *
     * @return those orders
     */
    @Transactional
    List<Long> endShift(String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        List<Stop> stops = routes.of(row).stops();
        List<Long> waiting = stops.stream()
                .filter(stop -> stop.kind() == Stop.Kind.PICKUP)
                .map(stop -> stop.order().id())
                .toList();
        if (stops.size() > 2 * waiting.size()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "orders_on_board",
                    "Courier %s has orders on board that nobody else can deliver.".formatted(courier));
        }
        takeBack(row, waiting, Ending.SHIFT_ENDED, null);
        offers.closeIfEmpty(courier);
        couriers.setShift(courier, null);
        return waiting;
    }

    private static CourierRow courier(Optional<CourierRow> row, String id) {
        return row.orElseThrow(() -> ApiException.notFound("courier", id));
    }

    /** The state of an order that this courier has, or has delivered. */
    private OrderState state(long order, String courier) {
        OrderState state = orders.lock(order).orElseThrow(() -> ApiException.notFound("order", order));
        String holder = orders.find(order).orElseThrow().courierId();
        if (!courier.equals(holder)) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "not_yours", "Courier %s does not have order %d.".formatted(courier, order));
        }
        return state;
    }

    private void move(long order, OrderState from, OrderState to) {
        if (!from.canBecome(to)) {
            throw refused(order, from, to);
        }
        if (!orders.change(order, from, to)) {
            throw refused(order, orders.lock(order).orElseThrow(), to);
        }
    }

    private static ApiException refused(long order, OrderState state, OrderState to) {
        return new ApiException(
                HttpStatus.CONFLICT, "wrong_state", "Order %d is %s and cannot become %s.".formatted(order, state, to));
    }

    private static ApiException doesNotFit(String courier, long order) {
        return new ApiException(
                HttpStatus.CONFLICT,
                "does_not_fit",
                "Courier %s cannot take order %d now, there is not enough room.".formatted(courier, order));
    }
}
