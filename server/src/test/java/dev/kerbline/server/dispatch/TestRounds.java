package dev.kerbline.server.dispatch;

import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Strategy;
import dev.kerbline.server.zones.TestLeases;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.boot.test.context.TestComponent;
import tools.jackson.databind.json.JsonMapper;

/** Planning rounds of this instance and of others. */
@TestComponent
public class TestRounds {

    private final Planner planner;
    private final TestLeases leases;
    private final SnapshotReader snapshots;
    private final Strategy strategy;
    private final TravelTimes travel;
    private final DispatchService dispatch;
    private final PlanningSettings settings;
    private final JsonMapper json;

    TestRounds(
            Planner planner,
            TestLeases leases,
            SnapshotReader snapshots,
            Strategy strategy,
            TravelTimes travel,
            DispatchService dispatch,
            PlanningSettings settings,
            JsonMapper json) {
        this.planner = planner;
        this.leases = leases;
        this.snapshots = snapshots;
        this.strategy = strategy;
        this.travel = travel;
        this.dispatch = dispatch;
        this.settings = settings;
        this.json = json;
    }

    public void plan() {
        planner.run();
    }

    Planner anotherPlanner() {
        return new Planner(
                leases.another(),
                snapshots,
                strategy,
                travel,
                dispatch,
                settings,
                json,
                new SimpleMeterRegistry(),
                ObservationRegistry.NOOP);
    }
}
