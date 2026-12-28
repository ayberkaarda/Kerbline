package dev.kerbline.server.positions;

import dev.kerbline.domain.Track;
import dev.kerbline.domain.Track.Judged;
import dev.kerbline.domain.Track.Verdict;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Judges every reading once, in the order of the courier, and tells the instances which ones to believe. */
@Component
class PositionListener {

    private static final Logger LOG = LoggerFactory.getLogger(PositionListener.class);

    private final TrackStore tracks;
    private final JsonMapper json;
    private final MeterRegistry metrics;
    private final Clock clock;
    private final Timer delay;

    PositionListener(TrackStore tracks, JsonMapper json, MeterRegistry metrics, Clock clock) {
        this.tracks = tracks;
        this.json = json;
        this.metrics = metrics;
        this.clock = clock;
        this.delay = metrics.timer("kerbline.positions.delay");
        for (Verdict verdict : Verdict.values()) {
            count(verdict, 0);
        }
    }

    @KafkaListener(
            id = "positions",
            groupId = "kerbline-positions",
            topics = PositionConfiguration.TOPIC,
            concurrency = "${kerbline.positions.threads:3}")
    void judge(List<ConsumerRecord<String, byte[]>> records) {
        Map<String, Track> before = tracks.find(new TreeSet<>(records.stream()
                .map(ConsumerRecord::key)
                .filter(key -> key != null)
                .toList()));
        Map<String, Track> changed = new HashMap<>();
        Map<String, CourierReading> believed = new LinkedHashMap<>();
        List<Verdict> verdicts = new ArrayList<>(records.size());
        List<Long> sent = new ArrayList<>(records.size());
        for (ConsumerRecord<String, byte[]> message : records) {
            CourierReading reading = read(message);
            if (reading == null) {
                LOG.warn("Not a position: partition {}, offset {}", message.partition(), message.offset());
                continue;
            }
            String id = reading.courierId();
            Track track = changed.getOrDefault(id, before.getOrDefault(id, Track.UNKNOWN));
            // The producer of this program wrote the time, so it is the clock of a server.
            Judged judged = track.judge(reading.reading(), Instant.ofEpochMilli(message.timestamp()));
            verdicts.add(judged.verdict());
            sent.add(message.timestamp());
            if (!judged.track().equals(track)) {
                changed.put(id, judged.track());
            }
            if (judged.verdict() == Verdict.ACCEPTED) {
                believed.put(id, reading);
            }
        }
        if (!changed.isEmpty()) {
            tracks.save(changed);
        }
        if (!believed.isEmpty()) {
            tracks.tell(List.copyOf(believed.values()));
        }
        // Only now: a batch that failed comes again.
        verdicts.forEach(verdict -> count(verdict, 1));
        long now = clock.millis();
        sent.forEach(at -> delay.record(Math.max(0, now - at), TimeUnit.MILLISECONDS));
    }

    /** Null if it is not a position, or one of another courier than the key says. It would come again and again. */
    private @Nullable CourierReading read(ConsumerRecord<String, byte[]> message) {
        try {
            CourierReading reading = json.readValue(message.value(), CourierReading.class);
            if (reading == null || reading.at() == null || !Objects.equals(reading.courierId(), message.key())) {
                return null;
            }
            // Refuses places that are not on earth.
            reading.reading();
            return reading;
        } catch (JacksonException | IllegalArgumentException _) {
            return null;
        }
    }

    private void count(Verdict verdict, int amount) {
        metrics.counter("kerbline.positions", "verdict", verdict.name()).increment(amount);
    }
}
