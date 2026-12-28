package dev.kerbline.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The last place of a courier that can be believed. Phones send late, twice, in the wrong order, and now and then from
 * the other end of the city.
 *
 * @param last the last believed reading, or null
 * @param doubted a reading that was impossible after {@code last}, or null
 * @param doubts how many readings in a row agree with {@code doubted}
 */
public record Track(Reading last, Reading doubted, int doubts) {

    /** A reading older than this says nothing about where the courier is, so nobody plans with it. */
    public static final Duration FRESH = Duration.ofSeconds(60);

    /** Clocks of phones are not exact. */
    static final Duration AHEAD = Duration.ofSeconds(10);

    /** Faster than any vehicle here in a city, so it is an error of the receiver. */
    static final double MAX_METERS_PER_SECOND = 45;

    /** Two exact receivers may still disagree by so much. */
    static final double NOISE_METERS = 150;

    /** So many readings that agree with each other are believed against the older one. */
    static final int ENOUGH_DOUBTS = 3;

    public static final Track UNKNOWN = new Track(null, null, 0);

    /** What became of a reading. */
    public enum Verdict {
        ACCEPTED,
        /** The same time as the last one. */
        DUPLICATE,
        /** Older than the last one, so it changes nothing. */
        OUT_OF_ORDER,
        /** Nobody could plan with it when it came. */
        TOO_OLD,
        /** The clock of the phone is wrong. */
        FROM_THE_FUTURE,
        /** Nobody rides that fast. */
        IMPOSSIBLE
    }

    /** The track after a reading, which is the same one unless the reading says something about the courier. */
    public record Judged(Verdict verdict, Track track) {}

    /**
     * Decides whether a reading is believed.
     *
     * @param receivedAt by the clock of the server
     */
    public Judged judge(Reading reading, Instant receivedAt) {
        if (reading.at().isAfter(receivedAt.plus(AHEAD))) {
            return new Judged(Verdict.FROM_THE_FUTURE, this);
        }
        if (last != null && reading.at().equals(last.at())) {
            return new Judged(Verdict.DUPLICATE, this);
        }
        if (last != null && reading.at().isBefore(last.at())) {
            return new Judged(Verdict.OUT_OF_ORDER, this);
        }
        if (reading.at().isBefore(receivedAt.minus(FRESH))) {
            return new Judged(Verdict.TOO_OLD, this);
        }
        if (last == null || isReachable(last, reading)) {
            return new Judged(Verdict.ACCEPTED, new Track(reading, null, 0));
        }
        // Perhaps the last one was the wrong one. Then the new ones agree with each other.
        if (doubted != null && !reading.at().isAfter(doubted.at())) {
            return new Judged(Verdict.OUT_OF_ORDER, this);
        }
        int agreeing = doubted != null && isReachable(doubted, reading) ? doubts + 1 : 1;
        return agreeing >= ENOUGH_DOUBTS
                ? new Judged(Verdict.ACCEPTED, new Track(reading, null, 0))
                : new Judged(Verdict.IMPOSSIBLE, new Track(last, reading, agreeing));
    }

    private static boolean isReachable(Reading from, Reading to) {
        double seconds = Duration.between(from.at(), to.at()).toMillis() / 1000.0;
        return from.place().metersTo(to.place()) <= NOISE_METERS + MAX_METERS_PER_SECOND * seconds;
    }

    /** The place to plan with, unless the courier was not heard of for too long. */
    public static Optional<Point> placeAt(Reading last, Instant now) {
        return last == null || last.at().isBefore(now.minus(FRESH)) ? Optional.empty() : Optional.of(last.place());
    }
}
