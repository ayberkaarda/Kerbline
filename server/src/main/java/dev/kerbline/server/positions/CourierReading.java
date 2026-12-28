package dev.kerbline.server.positions;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Reading;
import java.time.Instant;

/** What a phone said, in Kafka and on the way between the instances. */
record CourierReading(String courierId, Instant at, double latitude, double longitude) {

    static CourierReading of(String courierId, Reading reading) {
        return new CourierReading(
                courierId,
                reading.at(),
                reading.place().latitude(),
                reading.place().longitude());
    }

    Reading reading() {
        return new Reading(at, new Point(latitude, longitude));
    }
}
