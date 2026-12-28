package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Reading;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Budget;
import dev.kerbline.planning.Rescue;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.dispatch.RouteStore.Holding;
import dev.kerbline.server.positions.Whereabouts;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Takes orders back from couriers who do not answer, are lost or have fallen behind. */
@Component
class Keeper {

    private static final Logger LOG = LoggerFactory.getLogger(Keeper.class);

    private final OfferStore offers;
    private final CourierStore couriers;
    private final RouteStore routes;
    private final SnapshotReader snapshots;
    private final DispatchService dispatch;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final PlanningSettings planning;
    private final OfferSettings settings;
    private final Releases releases;
    private final MeterRegistry metrics;
    private final Clock clock;

    Keeper(
            OfferStore offers,
            CourierStore couriers,
            RouteStore routes,
            SnapshotReader snapshots,
            DispatchService dispatch,
            Whereabouts whereabouts,
            TravelTimes travel,
            PlanningSettings planning,
            OfferSettings settings,
            Releases releases,
            MeterRegistry metrics,
            Clock clock) {
        this.offers = offers;
        this.couriers = couriers;
        this.routes = routes;
        this.snapshots = snapshots;
        this.dispatch = dispatch;
        this.whereabouts = whereabouts;
        this.travel = travel;
        this.planning = planning;
        this.settings = settings;
        this.releases = releases;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Closes offers that nobody has answered. */
    void expire() {
        for (OfferStore.OfferRow offer : offers.expired()) {
            dispatch.expire(offer);
            releases.count(Ending.EXPIRED, offer.orders().size());
            metrics.counter("kerbline.offers", "answer", OfferStore.Answer.EXPIRED.name())
                    .increment();
        }
    }

    /**
     * Frees the orders of couriers who are lost. If that is more than half of them, the reason is not the couriers but
     * the way to here, and all of them would lose their orders for nothing.
     */
    void leaveTheLost() {
        if (!whereabouts.isCurrent()) {
            return;
        }
        Instant now = clock.instant();
        Instant limit = now.minus(settings.lost());
        List<CourierRow> onDuty = couriers.onDuty(now);
        List<CourierRow> lost = onDuty.stream()
                .filter(courier -> whereabouts
                        .lastOf(courier.id())
                        .map(Reading::at)
                        .filter(at -> at.isAfter(limit))
                        .isEmpty())
                .toList();
        if (lost.isEmpty()) {
            return;
        }
        if (2 * lost.size() > onDuty.size()) {
            LOG.warn("{} of {} couriers are silent. Nobody loses orders for that.", lost.size(), onDuty.size());
            return;
        }
        release(lost, holding -> !holding.pinned(), Ending.COURIER_LOST);
    }

    /**
     * Frees the orders of couriers whose shift is over, but who have not said that they go home. They have as much time
     * for that as somebody without a signal. Nobody else looks at couriers who are not on duty, so even an order that is
     * pinned would wait forever.
     */
    void endForgottenShifts() {
        release(couriers.offDuty(clock.instant().minus(settings.lost())), _ -> true, Ending.SHIFT_ENDED);
    }

    /** @param from as they were before anybody looked at their orders. If one has changed since then, nothing happens */
    private void release(List<CourierRow> from, Predicate<Holding> isFree, Ending why) {
        if (from.isEmpty()) {
            return;
        }
        Map<String, List<Long>> waiting = routes.waiting().stream()
                .filter(isFree)
                .collect(Collectors.groupingBy(
                        Holding::courierId, Collectors.mapping(Holding::orderId, Collectors.toList())));
        for (CourierRow courier : from) {
            List<Long> orders = waiting.getOrDefault(courier.id(), List.of());
            if (!orders.isEmpty()) {
                release(courier.id(), courier.version(), orders, why);
            }
        }
    }

    /** Frees orders that come too late with their courier, and in time with somebody else. */
    void helpThoseBehind() {
        // The couriers first. If an order is pinned after this, the version of its courier is another one.
        Snapshot snapshot = snapshots.couriersOnly();
        Set<String> asked = offers.open().keySet();
        Set<Long> movable = routes.waiting().stream()
                .filter(holding -> !holding.pinned() && !asked.contains(holding.courierId()))
                .map(Holding::orderId)
                .collect(Collectors.toSet());
        if (movable.isEmpty()) {
            return;
        }
        Map<String, List<Rescue.Behind>> behind = Rescue.find(
                        snapshot,
                        movable,
                        routes.refusals(List.copyOf(movable), snapshot.now().minus(settings.pause())),
                        settings.behind(),
                        travel,
                        Budget.of(planning.seed(), planning.iterations(), planning.time()))
                .stream()
                .collect(Collectors.groupingBy(Rescue.Behind::courierId));
        behind.forEach((courier, orders) -> release(
                courier,
                orders.getFirst().version(),
                orders.stream().map(Rescue.Behind::order).toList(),
                Ending.FELL_BEHIND));
    }

    private void release(String courier, long version, List<Long> orders, Ending why) {
        try {
            // If the courier has changed, the next look finds out what is true now.
            if (dispatch.release(courier, version, orders, why)) {
                LOG.info("Orders {} left courier {}: {}", orders, courier, why);
                releases.count(why, orders.size());
            }
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Could not take orders from courier {}: {}", courier, e.getMessage());
        }
    }

    /** The clock of the rounds. */
    @Component
    @ConditionalOnBooleanProperty("kerbline.planning.enabled")
    static class Rounds {

        private final Keeper keeper;
        private final Planner planner;

        Rounds(Keeper keeper, Planner planner) {
            this.keeper = keeper;
            this.planner = planner;
        }

        @Scheduled(fixedDelayString = "${kerbline.planning.every}")
        void next() {
            keeper.expire();
            planner.run();
        }

        @Scheduled(fixedDelayString = "10s", initialDelayString = "10s")
        void look() {
            keeper.endForgottenShifts();
            keeper.leaveTheLost();
            keeper.helpThoseBehind();
        }
    }
}
