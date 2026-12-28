package dev.kerbline.server.positions;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Track;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Where the couriers are, in the memory of this instance. It is only a copy: Redis has all of it. */
@Component
public class Whereabouts implements MessageListener {

    private static final TypeReference<List<CourierReading>> READINGS = new TypeReference<>() {};

    private static final Duration OLD = Duration.ofSeconds(30);

    private final Map<String, Reading> places = new ConcurrentHashMap<>();
    private final Set<String> moved = ConcurrentHashMap.newKeySet();
    private final TrackStore tracks;
    private final JsonMapper json;
    private final Clock clock;
    private volatile Instant reloadedAt = Instant.EPOCH;

    Whereabouts(TrackStore tracks, JsonMapper json, Clock clock) {
        this.tracks = tracks;
        this.json = json;
        this.clock = clock;
    }

    /** Where to plan from, unless the courier was not heard of for too long. */
    public Optional<Point> placeOf(String courier) {
        return Track.placeAt(places.get(courier), clock.instant());
    }

    /** The last place, however old it is, as long as anybody remembers it. */
    public Optional<Reading> lastOf(String courier) {
        return Optional.ofNullable(places.get(courier));
    }

    /** Who has moved since the last call. Only for one caller. */
    public Set<String> moved() {
        Set<String> all = new HashSet<>(moved);
        moved.removeAll(all);
        return all;
    }

    /** Whether this copy is as good as what Redis has. If not, nobody should be called lost because of it. */
    public boolean isCurrent() {
        return Duration.between(reloadedAt, clock.instant()).compareTo(OLD) < 0;
    }

    @Override
    public void onMessage(Message message, byte @Nullable [] pattern) {
        for (CourierReading reading : json.readValue(message.getBody(), READINGS)) {
            see(reading.courierId(), reading.reading());
        }
    }

    /** Redis does not repeat a message for who was not listening. */
    @Scheduled(fixedDelayString = "${kerbline.positions.reload:10s}")
    void reload() {
        tracks.all().forEach((id, track) -> {
            if (track.last() != null) {
                see(id, track.last());
            }
        });
        Instant forgotten = clock.instant().minus(TrackStore.KEEP);
        places.values().removeIf(reading -> reading.at().isBefore(forgotten));
        reloadedAt = clock.instant();
    }

    /** News can overtake each other. */
    private void see(String courier, Reading reading) {
        Reading before = places.get(courier);
        Reading after = places.merge(courier, reading, (old, now) -> now.at().isBefore(old.at()) ? old : now);
        if (!after.equals(before)) {
            moved.add(courier);
        }
    }
}
