package dev.kerbline.server.dispatch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How couriers are asked, and when an order leaves a courier again.
 *
 * @param timeout how long a courier has time to answer
 * @param pause how long somebody who did not want an order, or lost it, is not asked for it again
 * @param lost a courier who was not heard of for so long loses the orders that are not on board
 * @param behind an order that comes later than its promise by more than that goes to somebody who can keep it
 */
@ConfigurationProperties("kerbline.offers")
record OfferSettings(Duration timeout, Duration pause, Duration lost, Duration behind) {}
