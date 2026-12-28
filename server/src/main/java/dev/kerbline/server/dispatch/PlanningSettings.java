package dev.kerbline.server.dispatch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How this instance plans.
 *
 * @param patience how long an order waits for somebody who can keep the promise
 * @param horizon orders that are ready later than that are not planned yet
 * @param orders how many of them one round looks at
 */
@ConfigurationProperties("kerbline.planning")
record PlanningSettings(
        boolean enabled, Duration every, String strategy, Duration patience, Duration horizon, int orders) {}
