package dev.kerbline.geo;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.domain.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import org.junit.jupiter.api.Test;

class GridIndexTest {

    private record Move(int who, Point to, boolean leaves) {}

    /** Mostly one city, with a few places far away and near the poles, and some at exactly the same place. */
    @Provide
    Arbitrary<Point> places() {
        Arbitrary<Point> city = Combinators.combine(
                        Arbitraries.doubles().between(46, 46.1),
                        Arbitraries.doubles().between(14.4, 14.6))
                .as(Point::new);
        Arbitrary<Point> anywhere = Combinators.combine(
                        Arbitraries.doubles().between(-89, 89),
                        Arbitraries.doubles().between(-90, 90))
                .as(Point::new);
        return Arbitraries.frequencyOf(
                Tuple.of(8, city), Tuple.of(1, anywhere), Tuple.of(1, Arbitraries.just(new Point(46.05, 14.5))));
    }

    @Provide
    Arbitrary<List<Move>> moves() {
        return Combinators.combine(
                        Arbitraries.integers().between(0, 60),
                        places(),
                        Arbitraries.integers().between(0, 5).map(i -> i == 0))
                .as(Move::new)
                .list()
                .ofMaxSize(200);
    }

    /** The order is the one of somebody who measures all distances. */
    @Property(tries = 500)
    void findsWhatALookAtEverybodyFinds(
            @ForAll("moves") List<Move> moves, @ForAll("places") Point from, @ForAll("cells") double cell) {
        GridIndex<Integer> index = new GridIndex<>(cell, 46);
        Map<Integer, Point> truth = new HashMap<>();
        for (Move move : moves) {
            if (move.leaves()) {
                index.remove(move.who());
                truth.remove(move.who());
            } else {
                index.put(move.who(), move.to());
                truth.put(move.who(), move.to());
            }
        }
        List<Integer> expected = truth.entrySet().stream()
                .sorted(Comparator.comparingDouble((Map.Entry<Integer, Point> entry) -> from.metersTo(entry.getValue()))
                        .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .toList();
        List<Integer> found = new ArrayList<>();
        index.nearest(from).forEach(neighbour -> found.add(neighbour.key()));
        assertThat(found).isEqualTo(expected);
        assertThat(index.size()).isEqualTo(truth.size());
    }

    @Provide
    Arbitrary<Double> cells() {
        return Arbitraries.of(50.0, 300.0, 5_000.0);
    }

    @Test
    void nobodyIsNearInAnEmptyIndex() {
        assertThat(new GridIndex<String>(300, 46).nearest(new Point(46, 14))).isEmpty();
    }
}
