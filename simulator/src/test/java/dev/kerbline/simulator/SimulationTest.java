package dev.kerbline.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.geo.RoadMap;
import dev.kerbline.geo.RoadTimes;
import dev.kerbline.planning.Strategy;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SimulationTest {

    private static final RoadMap MAP = RoadMap.ljubljana();
    private static final RoadTimes TRAVEL = new RoadTimes(MAP, 2_000);
    private static final City CITY = City.of(MAP, 20, 1);

    static List<Strategy> strategies() {
        return Comparison.STRATEGIES;
    }

    private static Result play(Strategy strategy, long seed, int orders) {
        return new Simulation(Day.of(CITY, seed, orders, 12), strategy, TRAVEL, 30, true).run();
    }

    @ParameterizedTest
    @MethodSource("strategies")
    void theSameSeedIsTheSameDay(Strategy strategy) {
        Result first = play(strategy, 3, 80);
        assertThat(play(strategy, 3, 80).withoutTimes()).isEqualTo(first.withoutTimes());
        assertThat(play(strategy, 4, 80).withoutTimes()).isNotEqualTo(first.withoutTimes());
    }

    /** With enough couriers, everybody gets the order, and nearly everybody in time. */
    @ParameterizedTest
    @MethodSource("strategies")
    void aQuietDayGoesWell(Strategy strategy) {
        Result result = play(strategy, 1, 60);
        assertThat(result.orders()).isEqualTo(60);
        assertThat(result.never()).isZero();
        assertThat(result.inTime()).isGreaterThan(45);
        assertThat(result.meters() / 60).isBetween(500.0, 12_000.0);
    }

    @Test
    void whatHappensDoesNotDependOnThePlanner() {
        assertThat(Day.of(CITY, 9, 50, 5)).isEqualTo(Day.of(CITY, 9, 50, 5));
    }
}
