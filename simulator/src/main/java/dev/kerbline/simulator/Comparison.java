package dev.kerbline.simulator;

import dev.kerbline.geo.RoadMap;
import dev.kerbline.geo.RoadTimes;
import dev.kerbline.planning.BatchedMatching;
import dev.kerbline.planning.InsertionSearch;
import dev.kerbline.planning.NearestCourier;
import dev.kerbline.planning.Strategy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.ToDoubleFunction;

/**
 * Plays the same days with every strategy and prints a table. Usage: {@code [days] [couriers] [orders ...]}.
 *
 * <p>The days are invented, so the numbers compare strategies with each other. They do not say how a real city would
 * do.
 */
public final class Comparison {

    static final List<Strategy> STRATEGIES =
            List.of(new NearestCourier(), new BatchedMatching(), new InsertionSearch());

    /** A row of the table. */
    private record Row(String name, Strategy strategy, boolean isHelped) {}

    private static final List<Row> ROWS = List.of(
            new Row("nearest", new NearestCourier(), true),
            new Row("matching", new BatchedMatching(), true),
            new Row("insertion", new InsertionSearch(), true),
            new Row("matching, nobody helps", new BatchedMatching(), false));

    private static final int THREADS = 4;
    private static final int ITERATIONS = 200;
    private static final int SHOPS = 40;

    private Comparison() {}

    public static void main(String[] args) throws InterruptedException, ExecutionException {
        int days = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        int couriers = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        List<Integer> loads = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            loads.add(Integer.parseInt(args[i]));
        }
        RoadMap map = RoadMap.ljubljana();
        RoadTimes travel = new RoadTimes(map, 5_000);
        City city = City.of(map, SHOPS, 1);
        System.out.printf(
                "%d days, %d couriers on each, rounds every 20 s, %d iterations. %s%n%n",
                days, couriers, ITERATIONS, map.source());
        System.out.println("| Orders a day | Strategy | In time | Late ones, minutes | Not delivered | Moved |"
                + " Kilometers for an order | Waiting for an order, minutes | Planning p50 / p99 / longest, ms |");
        System.out.println("| --- | --- | --- | --- | --- | --- | --- | --- | --- |");
        try (ExecutorService threads = Executors.newFixedThreadPool(THREADS)) {
            for (int orders : loads.isEmpty() ? List.of(400, 600, 800) : loads) {
                for (Row row : ROWS) {
                    List<Callable<Result>> work = new ArrayList<>();
                    for (long seed = 1; seed <= days; seed++) {
                        Day day = Day.of(city, seed, orders, couriers);
                        work.add(() -> new Simulation(day, row.strategy(), travel, ITERATIONS, row.isHelped()).run());
                    }
                    List<Result> results = new ArrayList<>();
                    for (Future<Result> each : threads.invokeAll(work)) {
                        results.add(each.get());
                    }
                    print(orders, row.name(), results);
                }
            }
        }
    }

    private static void print(int orders, String name, List<Result> results) {
        double all = sum(results, Result::orders);
        double delivered = all - sum(results, Result::never);
        double late = sum(results, Result::late);
        double[] planning = results.stream()
                .flatMap(result -> result.planningMillis().stream())
                .mapToDouble(Double::doubleValue)
                .sorted()
                .toArray();
        System.out.printf(
                Locale.ROOT,
                "| %d | %s | %.1f %% | %.1f | %.0f | %.0f | %.2f | %.1f | %.1f / %.1f / %.0f |%n",
                orders,
                name,
                100 * sum(results, Result::inTime) / all,
                late == 0 ? 0 : sum(results, Result::lateMinutes) / late,
                sum(results, Result::never),
                sum(results, Result::moved),
                sum(results, Result::meters) / delivered / 1000,
                sum(results, Result::waitedMinutes) / delivered,
                planning[planning.length / 2],
                planning[(int) (planning.length * 0.99)],
                planning[planning.length - 1]);
    }

    private static double sum(List<Result> results, ToDoubleFunction<Result> what) {
        return results.stream().mapToDouble(what).sum();
    }
}
