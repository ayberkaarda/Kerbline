package dev.kerbline.planning;

import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Routing.Insertion;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Builds routes order by order and then improves them.
 *
 * <p>First the order that would lose the most by waiting gets its best courier, again and again. Then a few of the new
 * orders are taken out and put back in another way, and that is kept if it is not much worse than the best plan so
 * far. "Not much" becomes less with every iteration, so that the search leaves bad corners early and settles late.
 *
 * <p>Stops that couriers have already keep their order. People have seen that list.
 */
public final class InsertionSearch implements Strategy {

    /** So many couriers are asked for each order, and more only if none of them can do it. */
    private static final int CANDIDATES = 16;

    private static final int MOST_TAKEN_OUT = 8;

    /** An order without a courier costs more than anything else can. */
    private static final double OPEN = 1e6;

    /** How much worse a plan may be at the beginning, in minutes for each new order. */
    private static final double TOLERANCE = 1.5;

    @Override
    public String name() {
        return "insertion";
    }

    @Override
    public Plan plan(Snapshot snapshot, TravelTimes travel, Budget budget) {
        Routing routing = new Routing(snapshot, travel);
        if (routing.open() == 0 || routing.couriers() == 0) {
            return new Plan(List.of());
        }
        Search search = new Search(routing, budget);
        search.build(false);
        search.keep();
        search.improve();
        return routing.plan(search.best);
    }

    private static final class Search {

        private final Routing routing;
        private final Budget budget;
        private final Random random;
        private final Routing.Nearby[] candidates;
        /** Remembers insertions until the route of the courier changes. */
        private final Insertion[][] insertions;

        private final int[][] routes;
        private final int[] courierOf;
        private int[][] best;
        private double bestTotal = Double.POSITIVE_INFINITY;

        Search(Routing routing, Budget budget) {
            this.routing = routing;
            this.budget = budget;
            this.random = new Random(budget.seed());
            this.candidates = routing.nearest();
            this.insertions = new Insertion[routing.open()][routing.couriers()];
            this.routes = new int[routing.couriers()][];
            for (int c = 0; c < routes.length; c++) {
                routes[c] = routing.present(c);
            }
            this.courierOf = new int[routing.open()];
            Arrays.fill(courierOf, -1);
        }

        private double total() {
            double total = 0;
            for (int c = 0; c < routes.length; c++) {
                total += routing.extra(c, routes[c]);
            }
            return total + OPEN * Arrays.stream(courierOf).filter(c -> c < 0).count();
        }

        private void keep() {
            bestTotal = total();
            best = routes.clone();
        }

        /** Gives every order a courier that can have one. */
        private void build(boolean isRandom) {
            while (!budget.isOver()) {
                int order = -1;
                int courier = -1;
                double most = Double.NEGATIVE_INFINITY;
                for (int o = 0; o < courierOf.length; o++) {
                    if (courierOf[o] >= 0) {
                        continue;
                    }
                    int first = -1;
                    double cheapest = Routing.IMPOSSIBLE;
                    double second = Routing.IMPOSSIBLE;
                    for (int asked = 0; (asked < CANDIDATES || first < 0) && !budget.isOver(); asked++) {
                        int c = candidates[o].get(asked);
                        if (c < 0) {
                            break;
                        }
                        double cost = insertion(o, c).cost();
                        if (cost < cheapest) {
                            second = cheapest;
                            cheapest = cost;
                            first = c;
                        } else if (cost < second) {
                            second = cost;
                        }
                    }
                    if (first >= 0) {
                        // What it costs to come too late for the best courier. With only one, that is the promise.
                        double regret = Math.min(second, OPEN) - cheapest;
                        if (isRandom) {
                            regret *= 0.5 + random.nextDouble();
                        }
                        if (regret > most) {
                            most = regret;
                            order = o;
                            courier = first;
                        }
                    }
                }
                if (order < 0) {
                    return;
                }
                change(courier, Routing.insert(routes[courier], order, insertion(order, courier)));
                courierOf[order] = courier;
            }
        }

        private Insertion insertion(int order, int courier) {
            Insertion known = insertions[order][courier];
            if (known == null) {
                known = routing.insertion(courier, routes[courier], order);
                insertions[order][courier] = known;
            }
            return known;
        }

        private void change(int courier, int[] stops) {
            routes[courier] = stops;
            for (Insertion[] ofOrder : insertions) {
                ofOrder[courier] = null;
            }
        }

        private void improve() {
            double current = bestTotal;
            for (int i = 0; i < budget.iterations() && !budget.isOver(); i++) {
                int[][] routesBefore = routes.clone();
                int[] courierBefore = courierOf.clone();
                takeOut();
                build(true);
                if (budget.isOver()) {
                    // The last plan is perhaps not complete.
                    return;
                }
                double total = total();
                double tolerance = TOLERANCE * courierOf.length * (1 - (double) i / budget.iterations()) / 10;
                if (total < bestTotal - 1e-9) {
                    keep();
                    current = total;
                } else if (total <= Math.max(current, bestTotal + tolerance)) {
                    current = total;
                } else {
                    for (int c = 0; c < routes.length; c++) {
                        if (!Arrays.equals(routes[c], routesBefore[c])) {
                            change(c, routesBefore[c]);
                        }
                    }
                    System.arraycopy(courierBefore, 0, courierOf, 0, courierOf.length);
                }
            }
        }

        /** Some new orders that have something to do with each other. */
        private void takeOut() {
            int orders = courierOf.length;
            int first = random.nextInt(orders);
            int count = 1 + random.nextInt(Math.min(MOST_TAKEN_OUT, orders));
            boolean isNear = random.nextBoolean();
            Integer[] others = new Integer[orders];
            double[] distance = new double[orders];
            for (int o = 0; o < orders; o++) {
                others[o] = o;
                distance[o] = isNear ? routing.apart(first, o) * (0.5 + random.nextDouble()) : random.nextDouble();
            }
            distance[first] = -1;
            Arrays.sort(others, (a, b) -> Double.compare(distance[a], distance[b]));
            for (int i = 0; i < count; i++) {
                int order = others[i];
                if (courierOf[order] >= 0) {
                    change(courierOf[order], Routing.remove(routes[courierOf[order]], order));
                    courierOf[order] = -1;
                }
            }
        }
    }
}
