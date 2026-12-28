package dev.kerbline.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.RoadMap.Kind;
import dev.kerbline.geo.RoadMap.Road;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class RoadTimesTest {

    private static final RoadTimes LJUBLJANA = new RoadTimes(RoadMap.ljubljana(), 100);

    private static Point at(double north, double east) {
        return new Point(46 + north / 111_195, 14.5 + east / 111_195 / Math.cos(Math.toRadians(46)));
    }

    private static Road street(int from, int to, boolean isOneWay, Point... line) {
        return new Road(from, to, Kind.PRIMARY, true, !isOneWay, true, true, List.of(line));
    }

    /** A block of 900 m by 900 m. The north side is one-way to the west, but not for bikes. */
    private static final Point A = at(0, 0);

    private static final Point B = at(0, 900);
    private static final Point C = at(900, 900);
    private static final Point D = at(900, 0);
    private static final RoadTimes BLOCK = new RoadTimes(
            new RoadMap(
                    "a test",
                    5,
                    List.of(
                            street(0, 1, false, A, B),
                            street(1, 2, false, B, C),
                            street(2, 3, true, C, D),
                            street(3, 0, false, D, A),
                            // Nobody gets out of here again.
                            new Road(1, 4, Kind.PRIMARY, true, false, true, false, List.of(B, at(0, 1100))))),
            10);

    @Test
    void obeysOneWayStreets() {
        Point west = at(890, 100);
        Point east = at(910, 800);
        // 700 m at 9 m/s, and 10 m on foot at both ends.
        TravelTimes.Leg with = BLOCK.between(Vehicle.CAR, east, west);
        assertThat(with.meters()).isCloseTo(700, within(2));
        assertThat(with.seconds()).isCloseTo(78 + 14, within(2));
        TravelTimes.Leg against = BLOCK.between(Vehicle.CAR, west, east);
        assertThat(against.meters()).isCloseTo(100 + 2700 + 100, within(5));
        assertThat(BLOCK.between(Vehicle.BIKE, west, east).meters()).isCloseTo(700, within(2));
    }

    @Test
    void doesNotEnterWhatHasNoExit() {
        // The end of the dead end is 200 m east of B, so the nearest street is B itself.
        TravelTimes.Leg leg = BLOCK.between(Vehicle.CAR, at(0, 1100), at(0, 800));
        assertThat(leg.meters()).isCloseTo(100, within(2));
        assertThat(leg.seconds()).isCloseTo(200 * 10 / 14 + 100 / 9, within(3));
    }

    @Test
    void drawsTheWay() {
        TravelTimes.Path path = BLOCK.path(Vehicle.CAR, at(900, 100), at(900, 800));
        assertThat(path.isOnRoads()).isTrue();
        assertThat(path.line()).hasSize(6);
        assertThat(path.line().subList(1, 5)).containsExactly(D, A, B, C);
    }

    /** Both algorithms are written differently, so a mistake in one of them would show here. */
    @ParameterizedTest
    @EnumSource(Vehicle.class)
    void theDrawnWayTakesAsLongAsTheTableSays(Vehicle vehicle) {
        Random random = new Random(41);
        for (int i = 0; i < 300; i++) {
            Point from = somewhere(random);
            Point to = somewhere(random);
            TravelTimes.Path path = LJUBLJANA.path(vehicle, from, to);
            TravelTimes.Leg leg = LJUBLJANA.between(vehicle, from, to);
            assertThat(path.isOnRoads()).isTrue();
            assertThat(path.leg().seconds()).isCloseTo(leg.seconds(), within(1));
            // Two ways can take the same time, but that is rare.
            assertThat((double) path.leg().meters()).isCloseTo(leg.meters(), within(3.0));
            double drawn = IntStream.range(1, path.line().size())
                    .mapToDouble(
                            k -> path.line().get(k - 1).metersTo(path.line().get(k)))
                    .sum();
            assertThat(drawn).isCloseTo(path.leg().meters(), within(1.0));
            assertThat(leg.meters() + 1100.0).isGreaterThan(from.metersTo(to));
        }
    }

    private static Point somewhere(Random random) {
        return new Point(46.035 + random.nextDouble() * 0.04, 14.475 + random.nextDouble() * 0.06);
    }

    /** From the castle bridge to the main station and to the hospital. */
    @Test
    void knowsLjubljana() {
        Point center = new Point(46.0514, 14.5060);
        Point station = new Point(46.0581, 14.5106);
        Point north = new Point(46.0850, 14.4900);
        assertThat(LJUBLJANA.between(Vehicle.BIKE, center, station).seconds()).isBetween(150, 600);
        assertThat(LJUBLJANA.between(Vehicle.CAR, center, north).seconds()).isBetween(360, 1200);
        assertThat(LJUBLJANA.source()).contains("OpenStreetMap contributors").contains("ODbL");
    }

    @Test
    void whoIsNotOnTheMapGetsTheStraightLine() {
        Point center = new Point(46.0514, 14.5060);
        Point farAway = new Point(45.5, 13.7);
        TravelTimes.Leg line = new StraightLine().between(Vehicle.CAR, center, farAway);
        assertThat(LJUBLJANA.between(Vehicle.CAR, center, farAway)).isEqualTo(line);
        assertThat(LJUBLJANA.between(Vehicle.CAR, farAway, center).meters()).isEqualTo(line.meters());
        assertThat(LJUBLJANA.path(Vehicle.CAR, center, farAway))
                .isEqualTo(new TravelTimes.Path(line, List.of(center, farAway), false));
    }

    /** The rings of the search are narrow there, and it must not go on for ever. */
    @Test
    @Timeout(10)
    void thePolesAreNotOnTheMap() {
        Point center = new Point(46.0514, 14.5060);
        for (double latitude : new double[] {90, 89.9999, -90}) {
            Point pole = new Point(latitude, 14.5);
            assertThat(LJUBLJANA.between(Vehicle.CAR, center, pole))
                    .isEqualTo(new StraightLine().between(Vehicle.CAR, center, pole));
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "kerbline-roads 2\n",
                "kerbline-roads 1\nx\n1\n",
                "kerbline-roads 1\nx\n1\n5\n0\n",
                "kerbline-roads 1\nx\n1\n5 5\n1\n0 1 primary 15\n",
                "kerbline-roads 1\nx\n1\n5 5\n1\n0 0 river 15\n",
                "kerbline-roads 1\nx\n1\n5 5\n1\n0 0 primary 15 3\n",
            })
    void aBrokenFileIsRefused(String text) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(packed)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        assertThatThrownBy(() -> RoadMap.read(new ByteArrayInputStream(packed.toByteArray())))
                .isInstanceOf(IOException.class);
    }

    /** Prints what the decision in the documents is based on. */
    @Test
    void isFastEnough() {
        Random random = new Random(3);
        List<Point> stops = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            stops.add(somewhere(random));
        }
        RoadTimes times = new RoadTimes(RoadMap.ljubljana(), 100);
        for (int round = 0; round < 20; round++) {
            for (Point stop : stops) {
                LJUBLJANA.path(Vehicle.CAR, stops.getFirst(), stop);
                LJUBLJANA.between(Vehicle.CAR, stop, stops.get(round));
            }
        }
        double[] first = stops.stream()
                .mapToDouble(stop -> micros(() -> times.between(Vehicle.CAR, stops.getFirst(), stop)))
                .toArray();
        double[] again = stops.stream()
                .mapToDouble(stop -> micros(() -> times.between(Vehicle.CAR, stops.getFirst(), stop)))
                .toArray();
        double[] path = stops.stream()
                .mapToDouble(stop -> micros(() -> times.path(Vehicle.CAR, stops.getFirst(), stop)))
                .toArray();
        System.out.printf(
                "Median in microseconds: new stop %.0f, known stop %.1f, one way by A* %.0f%n",
                median(first), median(again), median(path));
        assertThat(median(again)).isLessThan(median(first));
    }

    private static double micros(Runnable work) {
        long start = System.nanoTime();
        work.run();
        return (System.nanoTime() - start) / 1e3;
    }

    private static double median(double[] values) {
        return Arrays.stream(values)
                .sorted()
                .skip(values.length / 2)
                .findFirst()
                .orElseThrow();
    }
}
