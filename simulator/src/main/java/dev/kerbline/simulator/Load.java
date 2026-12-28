package dev.kerbline.simulator;

import dev.kerbline.domain.Point;
import dev.kerbline.geo.GridIndex;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.LongAdder;
import tools.jackson.databind.JsonNode;

/**
 * Sends as many positions as the server takes, and measures how long it takes until everybody can see them. Usage:
 * {@code [seconds] [senders] [couriers]}. Also measures the index of couriers, without a server.
 */
public final class Load {

    private static final int BATCH = 100;
    private static final int WATCHED = 24;

    private final Server server = new Server();
    private final int seconds;
    private final int senders;
    private final int couriers;

    private Load(int seconds, int senders, int couriers) {
        this.seconds = seconds;
        this.senders = senders;
        this.couriers = couriers;
    }

    public static void main(String[] args) throws Exception {
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 30;
        int senders = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        int couriers = args.length > 2 ? Integer.parseInt(args[2]) : 10_000;
        lookups(couriers);
        new Load(seconds, senders, couriers).positions();
    }

    private static void lookups(int couriers) {
        Random random = new Random(1);
        GridIndex<Integer> index = new GridIndex<>(500, 46);
        for (int i = 0; i < couriers; i++) {
            index.put(i, somewhere(random));
        }
        int rounds = 200_000;
        double[] micros = new double[rounds];
        long found = 0;
        for (int i = 0; i < rounds; i++) {
            // Everybody moves while others look.
            index.put(random.nextInt(couriers), somewhere(random));
            Point from = somewhere(random);
            long start = System.nanoTime();
            Iterator<GridIndex.Neighbour<Integer>> near = index.nearest(from).iterator();
            for (int n = 0; n < 10 && near.hasNext(); n++) {
                found += near.next().key();
            }
            micros[i] = (System.nanoTime() - start) / 1e3;
        }
        // Without the first ones, when nothing is compiled yet.
        List<Double> warm = new ArrayList<>();
        for (int i = rounds / 4; i < rounds; i++) {
            warm.add(micros[i]);
        }
        print("The 10 nearest of %d couriers, microseconds".formatted(couriers), warm);
        if (found == 0) {
            throw new IllegalStateException("Nobody was found");
        }
    }

    private void positions() throws IOException, InterruptedException, ExecutionException {
        Random random = new Random(2);
        for (int i = 0; i < WATCHED; i++) {
            must(server.post("/v1/couriers", Map.of("id", watched(i), "vehicle", "SCOOTER", "capacity", 6)));
        }
        // Others than the last time, who would seem to jump to their new places.
        String run = "load-%d-".formatted(Instant.now().getEpochSecond());
        LongAdder sent = new LongAdder();
        Instant end = Instant.now().plusSeconds(seconds);
        List<Double> requests = Collections.synchronizedList(new ArrayList<>());
        List<Double> delays = new ArrayList<>();
        long start = System.nanoTime();
        double sending;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> work = new ArrayList<>();
            for (int s = 0; s < senders; s++) {
                int sender = s;
                work.add(threads.submit(() -> {
                    Random own = new Random(sender);
                    // Each courier has one sender, as in reality, so nothing overtakes.
                    int part = couriers / senders;
                    Point[] places = new Point[part];
                    Arrays.setAll(places, _ -> somewhere(own));
                    int next = 0;
                    while (Instant.now().isBefore(end)) {
                        List<Map<String, Object>> batch = new ArrayList<>();
                        for (int i = 0; i < BATCH; i++) {
                            // They move a little each time. The server would drop jumps, which is less work.
                            places[next] = moved(places[next], own);
                            batch.add(position(run + (sender * part + next), Instant.now(), places[next]));
                            next = (next + 1) % part;
                        }
                        long before = System.nanoTime();
                        must(server.post("/v1/positions", Map.of("positions", batch)));
                        requests.add((System.nanoTime() - before) / 1e6);
                        sent.add(BATCH);
                    }
                    return null;
                }));
            }
            // One second for the others to begin.
            Thread.sleep(Duration.ofSeconds(1));
            for (int i = 0; Instant.now().isBefore(end); i++) {
                delays.add(untilVisible(watched(i % WATCHED), random));
            }
            for (Future<?> each : work) {
                each.get();
            }
            sending = (System.nanoTime() - start) / 1e9;
        }
        // One of them in each partition waits behind everything that was sent before.
        for (int i = 0; i < WATCHED; i++) {
            untilVisible(watched(i), random);
        }
        double all = (System.nanoTime() - start) / 1e9;
        System.out.printf(
                Locale.ROOT,
                "Positions: %d sent in %.1f s by %d senders, %.0f/s accepted, %.0f/s judged and visible%n",
                sent.sum(),
                sending,
                senders,
                sent.sum() / sending,
                sent.sum() / all);
        print("A request with %d positions, milliseconds".formatted(BATCH), requests);
        print("From the phone until dispatchers see it, milliseconds", delays);
    }

    /** Sends a place and asks for the courier until it is there. */
    private double untilVisible(String courier, Random random) throws IOException, InterruptedException {
        Instant at = Instant.now();
        long start = System.nanoTime();
        must(server.post("/v1/positions", Map.of("positions", List.of(position(courier, at, near(random))))));
        while (System.nanoTime() - start < Duration.ofSeconds(60).toNanos()) {
            JsonNode position = must(server.get("/v1/couriers/" + courier)).path("position");
            if (!position.isNull()
                    && !Instant.parse(position.path("at").asString()).isBefore(at)) {
                return (System.nanoTime() - start) / 1e6;
            }
        }
        throw new IllegalStateException("The place of %s has not arrived".formatted(courier));
    }

    private static String watched(int number) {
        return "load-watched-" + number;
    }

    private static Map<String, Object> position(String courier, Instant at, Point place) {
        return Map.of(
                "courierId", courier,
                "at", at.toString(),
                "latitude", place.latitude(),
                "longitude", place.longitude());
    }

    private static Point somewhere(Random random) {
        return new Point(46.02 + random.nextDouble() * 0.07, 14.45 + random.nextDouble() * 0.11);
    }

    private static Point moved(Point place, Random random) {
        return new Point(
                place.latitude() + (random.nextDouble() - 0.5) * 0.0002,
                place.longitude() + (random.nextDouble() - 0.5) * 0.0002);
    }

    /** So near that it is believed at any speed. */
    private static Point near(Random random) {
        return new Point(46.05 + random.nextDouble() * 0.0005, 14.5);
    }

    private static JsonNode must(Server.Answer answer) {
        if (!answer.isFine()) {
            throw new IllegalStateException("%d %s".formatted(answer.status(), answer.body()));
        }
        return answer.body();
    }

    private static void print(String what, List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        System.out.printf(
                Locale.ROOT,
                "%s: p50 %.1f, p99 %.1f, longest %.1f (%d measured)%n",
                what,
                sorted.get(sorted.size() / 2),
                sorted.get((int) (sorted.size() * 0.99)),
                sorted.getLast(),
                sorted.size());
    }
}
