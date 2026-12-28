package dev.kerbline.server.zones;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How instances share the city.
 *
 * @param instance the name of this one, different from all others. Empty means a random one
 * @param lease who does not say anything for so long loses its zones
 * @param reach couriers so many meters beyond the border of a zone are planned with too
 */
@ConfigurationProperties("kerbline.zones")
public record ZoneSettings(String instance, Duration lease, double reach) {}
