package dev.kerbline.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

class AssignmentTest {

    /** Against trying everything. */
    @Property(tries = 1000)
    void nothingIsCheaper(
            @ForAll long seed,
            @ForAll @IntRange(min = 1, max = 6) int rows,
            @ForAll @IntRange(min = 1, max = 6) int columns) {
        Random random = new Random(seed);
        double[][] costs = new double[rows][columns];
        for (double[] row : costs) {
            for (int c = 0; c < columns; c++) {
                // New orders can also make a route cheaper.
                row[c] = random.nextInt(3) == 0 ? Assignment.FORBIDDEN : random.nextInt(-5, 40);
            }
        }
        int[] result = Assignment.solve(costs);

        Set<Integer> used = new HashSet<>();
        double sum = 0;
        for (int row = 0; row < rows; row++) {
            if (result[row] < 0) {
                sum += Assignment.FORBIDDEN;
            } else {
                assertThat(used.add(result[row])).isTrue();
                assertThat(costs[row][result[row]]).isLessThan(Assignment.FORBIDDEN);
                sum += costs[row][result[row]];
            }
        }
        assertThat(sum).isCloseTo(cheapest(costs, 0, 0), within(1e-3));
    }

    private static double cheapest(double[][] costs, int row, int used) {
        if (row == costs.length) {
            return 0;
        }
        double best = Assignment.FORBIDDEN + cheapest(costs, row + 1, used);
        for (int c = 0; c < costs[row].length; c++) {
            if ((used & 1 << c) == 0 && costs[row][c] < Assignment.FORBIDDEN) {
                best = Math.min(best, costs[row][c] + cheapest(costs, row + 1, used | 1 << c));
            }
        }
        return best;
    }

    @Test
    void nobodyIsLeftToGiveAnythingTo() {
        assertThat(Assignment.solve(new double[0][0])).isEmpty();
        assertThat(Assignment.solve(new double[2][0])).containsExactly(-1, -1);
    }
}
