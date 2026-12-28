package dev.kerbline.server.dispatch;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;

/**
 * How this instance plans.
 *
 * @param seed for strategies that try things at random
 * @param iterations what a round does at most
 * @param time when a round stops, even if it could go on
 * @param patience how long an order waits for somebody who can keep the promise
 * @param horizon orders that are ready later than that are not planned yet
 * @param orders how many of them one round looks at
 * @param map the streets of the city. Without them, all ways are straight lines
 * @param stops of how many stops the ways from everywhere are remembered
 */
@ConfigurationProperties("kerbline.planning")
record PlanningSettings(
        boolean enabled,
        Duration every,
        String strategy,
        long seed,
        int iterations,
        Duration time,
        Duration patience,
        Duration horizon,
        int orders,
        @Nullable Resource map,
        int stops) {}
