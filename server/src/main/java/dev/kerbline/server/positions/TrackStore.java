package dev.kerbline.server.positions;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Track;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.connection.RedisHashCommands.HashFieldSetOption;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The last place of each courier, for all instances. Redis forgets it when the courier is not heard of any more. */
@Repository
class TrackStore {

    static final String CHANNEL = "kerbline:places";

    private static final String KEY = "kerbline:tracks";

    /** Much longer than a place is good for planning, so that people see where a lost courier was. */
    static final Duration KEEP = Duration.ofMinutes(10);

    /** A track as it is stored. */
    private record Stored(@Nullable Place last, @Nullable Place doubted, int doubts) {

        record Place(Instant at, double latitude, double longitude) {

            static @Nullable Place of(@Nullable Reading reading) {
                return reading == null
                        ? null
                        : new Place(
                                reading.at(),
                                reading.place().latitude(),
                                reading.place().longitude());
            }

            static @Nullable Reading reading(@Nullable Place place) {
                return place == null ? null : new Reading(place.at, new Point(place.latitude, place.longitude));
            }
        }

        static Stored of(Track track) {
            return new Stored(Place.of(track.last()), Place.of(track.doubted()), track.doubts());
        }

        Track track() {
            return new Track(Place.reading(last), Place.reading(doubted), doubts);
        }
    }

    private final StringRedisTemplate redis;
    private final HashOperations<String, String, String> hash;
    private final JsonMapper json;

    TrackStore(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.hash = redis.opsForHash();
        this.json = json;
    }

    /** The tracks of some couriers. One that is not in the answer is unknown. */
    Map<String, Track> find(Collection<String> couriers) {
        List<String> ids = new ArrayList<>(couriers);
        List<String> values = hash.multiGet(KEY, ids);
        Map<String, Track> tracks = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            if (values.get(i) != null) {
                tracks.put(ids.get(i), track(values.get(i)));
            }
        }
        return tracks;
    }

    Map<String, Track> all() {
        Map<String, Track> tracks = new HashMap<>();
        hash.entries(KEY).forEach((id, value) -> tracks.put(id, track(value)));
        return tracks;
    }

    void save(Map<String, Track> tracks) {
        Map<String, String> values = new HashMap<>();
        tracks.forEach((id, track) -> values.put(id, json.writeValueAsString(Stored.of(track))));
        hash.putAndExpire(KEY, values, HashFieldSetOption.upsert(), Expiration.from(KEEP));
    }

    /** Tells all instances. Who misses it reads everything again soon. */
    void tell(List<CourierReading> places) {
        redis.convertAndSend(CHANNEL, json.writeValueAsString(places));
    }

    private Track track(String value) {
        return json.readValue(value, Stored.class).track();
    }
}
