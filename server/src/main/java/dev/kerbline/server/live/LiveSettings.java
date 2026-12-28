package dev.kerbline.server.live;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How people watch.
 *
 * @param every how often they are told what is new
 * @param keys how often it is checked that the keys behind open streams still work
 * @param dispatchers how many may watch everything on one instance
 * @param recipients how many may watch their order on one instance
 * @param secret what the links of recipients are signed with. All instances need the same
 * @param after how long a link works after the order is over
 */
@ConfigurationProperties("kerbline.live")
record LiveSettings(Duration every, Duration keys, int dispatchers, int recipients, String secret, Duration after) {

    private static final int SHORTEST = 32;

    LiveSettings {
        if (secret.length() < SHORTEST) {
            throw new IllegalArgumentException("kerbline.live.secret needs %d characters or more".formatted(SHORTEST));
        }
    }
}
