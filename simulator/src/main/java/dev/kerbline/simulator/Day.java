package dev.kerbline.simulator;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Everything that happens on a day whatever the planner does: who orders what, who works when, how late kitchens are
 * and when phones are silent. The same seed is the same day.
 */
record Day(Instant begins, List<Request> requests, List<Worker> workers) {

    static final Duration LENGTH = Duration.ofHours(10);

    /** Shops do not deliver to homes that are farther away, in meters. */
    private static final double FARTHEST = 2_500;

    /**
     * An order of the day.
     *
     * @param order what the planner is told
     * @param reallyReadyAt what the courier finds out at the counter
     */
    record Request(Order order, Instant placedAt, Instant reallyReadyAt) {}

    /** A courier of the day. */
    record Worker(
            String id,
            Vehicle vehicle,
            int capacity,
            Point startsAt,
            Instant shiftBegins,
            Instant shiftEnds,
            List<Silence> silences) {

        boolean isSilent(Instant now) {
            return silences.stream()
                    .anyMatch(silence -> !now.isBefore(silence.from()) && now.isBefore(silence.until()));
        }
    }

    /** A time without any position. */
    record Silence(Instant from, Instant until) {}

    static Day of(City city, long seed, int orders, int couriers) {
        Random random = new Random(seed);
        Instant begins = Instant.parse("2026-01-05T10:00:00Z").plus(Duration.ofDays(seed));
        List<Request> requests = new ArrayList<>();
        for (int i = 0; i < orders; i++) {
            requests.add(request(city, begins, random));
        }
        requests.sort(Comparator.comparing(Request::placedAt));
        List<Request> numbered = new ArrayList<>();
        for (Request request : requests) {
            Order order = request.order();
            numbered.add(new Request(
                    new Order(
                            numbered.size() + 1,
                            order.pickup(),
                            order.dropoff(),
                            order.size(),
                            order.readyAt(),
                            order.dueFrom(),
                            order.dueUntil()),
                    request.placedAt(),
                    request.reallyReadyAt()));
        }
        List<Worker> workers = new ArrayList<>();
        for (int i = 0; i < couriers; i++) {
            workers.add(worker(city, begins, i, random));
        }
        return new Day(begins, List.copyOf(numbered), List.copyOf(workers));
    }

    private static Request request(City city, Instant begins, Random random) {
        Instant placed = begins.plusSeconds((long) (hour(random) * 3600));
        Instant ready = placed.plusSeconds(480 + random.nextInt(720));
        // Most kitchens keep what they say.
        long delay = random.nextInt(100) < 15 ? 180 + random.nextInt(540) : 0;
        Instant until = ready.plusSeconds(1500 + 300L * random.nextInt(4));
        int size = 1 + (int) Math.min(5, Math.abs(random.nextGaussian()) * 2);
        Point shop = city.shops().get(random.nextInt(city.shops().size()));
        Point home;
        do {
            home = city.homes().get(random.nextInt(city.homes().size()));
        } while (shop.metersTo(home) > FARTHEST);
        return new Request(new Order(1, shop, home, size, ready, placed, until), placed, ready.plusSeconds(delay));
    }

    /** Hours after the beginning: around lunch, around dinner, or any time. */
    private static double hour(Random random) {
        double latest = LENGTH.toHours() - 1.0;
        while (true) {
            int kind = random.nextInt(10);
            double hour = kind < 3
                    ? 2.25 + random.nextGaussian() * 0.6
                    : kind < 7 ? 8.0 + random.nextGaussian() * 0.8 : random.nextDouble() * latest;
            if (hour >= 0.25 && hour <= latest) {
                return hour;
            }
        }
    }

    private static Worker worker(City city, Instant begins, int number, Random random) {
        int kind = random.nextInt(10);
        Vehicle vehicle = kind < 4 ? Vehicle.BIKE : kind < 8 ? Vehicle.SCOOTER : Vehicle.CAR;
        int capacity = switch (vehicle) {
            case BIKE -> 6;
            case SCOOTER -> 8;
            case CAR -> 14;
        };
        // A third works at lunch, a third at dinner and a third in between.
        long from = new long[] {0, 5, 2}[number % 3];
        long until = new long[] {5, 10, 9}[number % 3];
        Instant shiftBegins = begins.plus(Duration.ofHours(from));
        Instant shiftEnds = begins.plus(Duration.ofHours(until));
        List<Silence> silences = new ArrayList<>();
        for (Instant at = shiftBegins; at.isBefore(shiftEnds); at = at.plusSeconds(600)) {
            if (random.nextInt(100) < 3) {
                Instant silent = at.plusSeconds(random.nextInt(300));
                silences.add(new Silence(silent, silent.plusSeconds(120 + random.nextInt(240))));
            }
        }
        return new Worker(
                "courier-%02d".formatted(number + 1),
                vehicle,
                capacity,
                city.shops().get(random.nextInt(city.shops().size())),
                shiftBegins,
                shiftEnds,
                List.copyOf(silences));
    }
}
