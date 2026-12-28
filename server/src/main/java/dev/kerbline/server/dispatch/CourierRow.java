package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Vehicle;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A courier as it is stored.
 *
 * @param shiftEndsAt null if the courier is not on duty
 */
record CourierRow(
        String id, Vehicle vehicle, int capacity, @Nullable Instant shiftEndsAt, long version) {}
