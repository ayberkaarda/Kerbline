package dev.kerbline.planning;

import dev.kerbline.geo.TravelTimes;
import java.util.Arrays;

/**
 * Looks at all orders and couriers at once. Each courier gets at most one order, at the best place in the route, so
 * that all together cost the least. What is left goes through the same again, with the new routes.
 */
public final class BatchedMatching implements Strategy {

    /** So many couriers are asked for each order, and more only if none of them can do it. */
    private static final int CANDIDATES = 30;

    @Override
    public String name() {
        return "matching";
    }

    @Override
    public Plan plan(Snapshot snapshot, TravelTimes travel, Budget budget) {
        Routing routing = new Routing(snapshot, travel);
        Routing.Nearby[] nearest = routing.nearest();
        int[][] routes = new int[routing.couriers()][];
        for (int c = 0; c < routes.length; c++) {
            routes[c] = routing.present(c);
        }
        Routing.Insertion[][] insertions = new Routing.Insertion[routing.open()][routing.couriers()];
        boolean[] isDone = new boolean[routing.open()];
        boolean isBetter = routes.length > 0;
        while (isBetter && !budget.isOver()) {
            double[][] costs = costs(routing, nearest, routes, insertions, isDone, budget);
            int[] couriers = Assignment.solve(costs);
            isBetter = false;
            for (int o = 0; o < couriers.length; o++) {
                int courier = couriers[o];
                if (courier >= 0) {
                    routes[courier] = Routing.insert(routes[courier], o, insertions[o][courier]);
                    isDone[o] = true;
                    isBetter = true;
                    for (Routing.Insertion[] ofOrder : insertions) {
                        ofOrder[courier] = null;
                    }
                }
            }
        }
        return routing.plan(routes);
    }

    private static double[][] costs(
            Routing routing,
            Routing.Nearby[] nearest,
            int[][] routes,
            Routing.Insertion[][] insertions,
            boolean[] isDone,
            Budget budget) {
        double[][] costs = new double[routing.open()][routes.length];
        for (int o = 0; o < costs.length; o++) {
            Arrays.fill(costs[o], Assignment.FORBIDDEN);
            if (isDone[o]) {
                continue;
            }
            boolean isPossible = false;
            for (int asked = 0; (asked < CANDIDATES || !isPossible) && !budget.isOver(); asked++) {
                int courier = nearest[o].get(asked);
                if (courier < 0) {
                    break;
                }
                Routing.Insertion insertion = insertions[o][courier];
                if (insertion == null) {
                    insertion = routing.insertion(courier, routes[courier], o);
                    insertions[o][courier] = insertion;
                }
                if (insertion.isPossible()) {
                    costs[o][courier] = insertion.cost();
                    isPossible = true;
                }
            }
        }
        return costs;
    }
}
