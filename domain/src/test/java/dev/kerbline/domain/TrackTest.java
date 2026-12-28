package dev.kerbline.domain;

import static dev.kerbline.domain.Track.Verdict.ACCEPTED;
import static dev.kerbline.domain.Track.Verdict.DUPLICATE;
import static dev.kerbline.domain.Track.Verdict.FROM_THE_FUTURE;
import static dev.kerbline.domain.Track.Verdict.IMPOSSIBLE;
import static dev.kerbline.domain.Track.Verdict.OUT_OF_ORDER;
import static dev.kerbline.domain.Track.Verdict.TOO_OLD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.domain.Track.Judged;
import dev.kerbline.domain.Track.Verdict;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrackTest {

    private static final Instant START = Instant.parse("2026-12-28T12:00:00Z");
    private static final Point HERE = new Point(46.0500, 14.5000);
    private static final Point NEXT_CORNER = new Point(46.0510, 14.5000);
    private static final Point FAR_AWAY = new Point(46.1500, 14.5000);

    private static Reading at(int seconds, Point place) {
        return new Reading(START.plusSeconds(seconds), place);
    }

    /** Judges readings that arrive at once. */
    private static List<Verdict> judge(Reading... readings) {
        Track track = Track.UNKNOWN;
        List<Verdict> verdicts = new ArrayList<>();
        for (Reading reading : readings) {
            Judged judged = track.judge(reading, START.plusSeconds(60));
            verdicts.add(judged.verdict());
            track = judged.track();
        }
        return verdicts;
    }

    @Test
    void aNewerReadingReplacesTheLastOne() {
        assertThat(judge(at(1, HERE), at(5, NEXT_CORNER), at(5, NEXT_CORNER), at(3, HERE)))
                .containsExactly(ACCEPTED, ACCEPTED, DUPLICATE, OUT_OF_ORDER);
    }

    @Test
    void clocksAndDelaysHaveLimits() {
        assertThat(judge(at(-1, HERE), at(0, HERE), at(70, HERE), at(71, HERE)))
                .containsExactly(TOO_OLD, ACCEPTED, ACCEPTED, FROM_THE_FUTURE);
    }

    @Test
    void oneJumpIsNotBelieved() {
        assertThat(judge(at(1, HERE), at(5, FAR_AWAY), at(9, NEXT_CORNER)))
                .containsExactly(ACCEPTED, IMPOSSIBLE, ACCEPTED);
    }

    @Test
    void aWrongFirstReadingIsForgottenAfterThreeThatAgree() {
        assertThat(judge(at(1, FAR_AWAY), at(5, HERE), at(9, NEXT_CORNER), at(13, HERE), at(17, HERE)))
                .containsExactly(ACCEPTED, IMPOSSIBLE, IMPOSSIBLE, ACCEPTED, ACCEPTED);
    }

    /** Otherwise the same message, sent three times, would be believed. */
    @Test
    void aRepeatedJumpDoesNotAgreeWithItself() {
        assertThat(judge(at(1, HERE), at(5, FAR_AWAY), at(5, FAR_AWAY), at(5, FAR_AWAY)))
                .containsExactly(ACCEPTED, IMPOSSIBLE, OUT_OF_ORDER, OUT_OF_ORDER);
    }

    @Test
    void anOldPlaceIsNoPlace() {
        Reading reading = at(0, HERE);
        assertThat(Track.placeAt(reading, START.plusSeconds(60))).contains(HERE);
        assertThat(Track.placeAt(reading, START.plusSeconds(61))).isEmpty();
        assertThat(Track.placeAt(null, START)).isEmpty();
    }
}
