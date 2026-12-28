package dev.kerbline.server.positions;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The topic of the positions.
 *
 * @param keep how long a reading stays in it. It is the only place where the way of a courier can be read
 */
@ConfigurationProperties("kerbline.positions")
record PositionSettings(int partitions, short replication, Duration keep) {}
