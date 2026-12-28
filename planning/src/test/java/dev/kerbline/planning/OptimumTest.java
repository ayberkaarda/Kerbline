package dev.kerbline.planning;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.geo.StraightLine;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How far the strategies are from the best plan there is. Only for few orders, because this tries every route. */
class OptimumTest {

    private static final int WORLDS = 150;
    private static final int ORDERS = 4;
    private static final int COURIERS = 3;
    private static final double OPEN = 1e6;

    private final StraightLine travel = new StraightLine();

    /** For each group of orders, as bits, the cheapest route of a courier with all of them. */
    private static double[] cheapest(Routing routing, int courier) {
        double[] best = new double[1 << ORDERS];
        Arrays.fill(best, Routing.IMPOSSIBLE);
        collect(routing, courier, routing.present(courier), 0, 0, best);
        return best;
    }

    /** Puts orders in at all places, by their numbers, so that no route comes twice. */
    private static void collect(Routing routing, int courier, int[] stops, int orders, int next, double[] best) {
        best[orders] = Math.min(best[orders], routing.extra(courier, stops));
        for (int order = next; order < ORDERS; order++) {
            for (int pickup = 0; pickup <= stops.length; pickup++) {
                for (int dropoff = pickup; dropoff <= stops.length; dropoff++) {
                    int[] with = Routing.insert(stops, order, new Routing.Insertion(0, pickup, dropoff));
                    collect(routing, courier, with, orders | 1 << order, order + 1, best);
                }
            }
        }
    }

    private Score optimum(Snapshot snapshot) {
        Routing routing = new Routing(snapshot, travel);
        double[] together = new double[1 << ORDERS];
        for (int orders = 0; orders < together.length; orders++) {
            together[orders] = OPEN * Integer.bitCount(orders);
        }
        // What is left for the couriers so far, one courier after the other.
        for (int courier = 0; courier < COURIERS; courier++) {
            double[] own = cheapest(routing, courier);
            double[] next = new double[together.length];
            for (int orders = 0; orders < next.length; orders++) {
                next[orders] = Routing.IMPOSSIBLE;
                for (int mine = orders; ; mine = (mine - 1) & orders) {
                    next[orders] = Math.min(next[orders], own[mine] + together[orders & ~mine]);
                    if (mine == 0) {
                        break;
                    }
                }
            }
            together = next;
        }
        double total = together[together.length - 1];
        int open = (int) Math.round(total / OPEN);
        return new Score(open, new Cost(total - open * OPEN, 0, 0, 0, 0));
    }

    @Test
    void nobodyIsBetterThanTheOptimumAndTheSearchIsNear() {
        List<Strategy> strategies = List.of(new NearestCourier(), new BatchedMatching(), new InsertionSearch());
        int[] sameOrders = new int[3];
        int[] exact = new int[3];
        double[] cost = new double[3];
        double[] best = new double[3];
        for (long seed = 0; seed < WORLDS; seed++) {
            Snapshot snapshot = Worlds.world(seed, ORDERS, COURIERS, 1);
            Score optimum = optimum(snapshot);
            for (int i = 0; i < 3; i++) {
                Score score = Score.of(snapshot, strategies.get(i).plan(snapshot, travel, Budget.of(1, 300)), travel);
                assertThat(score.open()).isGreaterThanOrEqualTo(optimum.open());
                if (score.open() == optimum.open()) {
                    double gap = score.cost().total() - optimum.cost().total();
                    assertThat(gap).isGreaterThan(-1e-4);
                    sameOrders[i]++;
                    exact[i] += gap < 1e-4 ? 1 : 0;
                    cost[i] += score.cost().total();
                    best[i] += optimum.cost().total();
                }
            }
        }
        for (int i = 0; i < 3; i++) {
            System.out.printf(
                    "%s: as many orders as the optimum in %d of %d worlds, the optimum itself in %d, cost %.1f %% above"
                            + " it%n",
                    strategies.get(i).name(), sameOrders[i], WORLDS, exact[i], 100 * (cost[i] / best[i] - 1));
        }
        assertThat(sameOrders[2]).isGreaterThan(WORLDS * 95 / 100);
        assertThat(cost[2] / best[2]).isLessThan(1.02);
    }
}
