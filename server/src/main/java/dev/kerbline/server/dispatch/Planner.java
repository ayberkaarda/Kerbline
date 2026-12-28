package dev.kerbline.server.dispatch;

import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Budget;
import dev.kerbline.planning.Candidate;
import dev.kerbline.planning.Plan;
import dev.kerbline.planning.Snapshot;
import dev.kerbline.planning.Strategy;
import dev.kerbline.server.zones.Leases;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Looks for couriers for the orders of its zones, again and again. A round reads the world, plans without holding a lock, and asks each
 * courier on their own, so what has changed meanwhile only voids its own part.
 */
@Component
class Planner {

    private static final Logger LOG = LoggerFactory.getLogger(Planner.class);

    /** So many couriers are remembered with each order, to explain the choice. */
    private static final int COMPARED = 8;

    private final Leases leases;
    private final SnapshotReader snapshots;
    private final Strategy strategy;
    private final TravelTimes travel;
    private final DispatchService dispatch;
    private final PlanningSettings settings;
    private final JsonMapper json;
    private final ObservationRegistry observations;
    private final Timer planning;
    private final Counter stored;
    private final Counter refused;

    Planner(
            Leases leases,
            SnapshotReader snapshots,
            Strategy strategy,
            TravelTimes travel,
            DispatchService dispatch,
            PlanningSettings settings,
            JsonMapper json,
            MeterRegistry metrics,
            ObservationRegistry observations) {
        this.leases = leases;
        this.snapshots = snapshots;
        this.strategy = strategy;
        this.travel = travel;
        this.dispatch = dispatch;
        this.settings = settings;
        this.json = json;
        this.observations = observations;
        this.planning = metrics.timer("kerbline.planning", "strategy", strategy.name());
        this.stored = metrics.counter("kerbline.assignments", "result", "offered");
        this.refused = metrics.counter("kerbline.assignments", "result", "refused");
    }

    /** What a round has done. */
    record Round(int planned, int offered) {}

    Round run() {
        return Objects.requireNonNull(
                Observation.createNotStarted("kerbline.round", observations).observe(this::plan));
    }

    private Round plan() {
        Leases.Held held = leases.renew();
        Snapshot snapshot = snapshots.read(held.zones());
        if (snapshot.orders().isEmpty() || snapshot.couriers().isEmpty()) {
            return new Round(0, 0);
        }
        Plan plan = planning.record(() ->
                strategy.plan(snapshot, travel, Budget.of(settings.seed(), settings.iterations(), settings.time())));
        Map<Long, String> candidates = new HashMap<>();
        Candidate.explain(snapshot, plan, travel, COMPARED)
                .forEach((order, compared) -> candidates.put(order, CandidateView.json(json, compared)));
        int planned = 0;
        int kept = 0;
        for (Plan.NewRoute route : plan.routes()) {
            planned += route.orders().size();
            try {
                List<Long> orders = dispatch.offer(route, strategy.name(), candidates, held);
                kept += orders.size();
            } catch (DataAccessException | TransactionException e) {
                // The next round plans it again.
                LOG.warn("Could not store the route of courier {}: {}", route.courierId(), e.getMessage());
            }
        }
        stored.increment(kept);
        refused.increment(planned - kept);
        return new Round(planned, kept);
    }
}
