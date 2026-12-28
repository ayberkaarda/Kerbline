package dev.kerbline.server.dispatch;

import dev.kerbline.server.dispatch.RouteStore.Ending;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springframework.stereotype.Component;

/** Counts the orders that came back from their couriers, and why. */
@Component
class Releases {

    private final MeterRegistry metrics;

    Releases(MeterRegistry metrics) {
        this.metrics = metrics;
        // A rate needs to see the counter before it grows.
        for (Ending why : List.of(
                Ending.REJECTED,
                Ending.EXPIRED,
                Ending.GIVEN_BACK,
                Ending.COURIER_LOST,
                Ending.FELL_BEHIND,
                Ending.SHIFT_ENDED,
                Ending.UNASSIGNED)) {
            count(why, 0);
        }
    }

    /** Call it when the change is stored. */
    void count(Ending why, int orders) {
        metrics.counter("kerbline.releases", "reason", why.name()).increment(orders);
    }
}
