package dev.kerbline.simulator;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.RoadMap;
import dev.kerbline.geo.RoadTimes;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Timetable;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import tools.jackson.databind.JsonNode;

/**
 * Brings a running server to life, in real time: shops that send orders, and couriers who answer offers, ride, wait, and
 * lose their signal now and then. Usage: {@code [couriers] [seconds between orders]}.
 */
public final class Live {

    private static final Duration STEP = Duration.ofSeconds(2);
    private static final Duration SHIFT = Duration.ofHours(8);
    private static final int SHOPS = 24;
    private static final List<String> SHOP_NAMES = List.of(
            "Copper Ladle",
            "Drift Diner",
            "Fig & Barrel",
            "Night Oven",
            "Tin Kettle",
            "Moss Pantry",
            "Paper Lantern",
            "Juniper Hall",
            "Salt Counter",
            "Plum & Rye",
            "Blue Colander",
            "Third Table");
    private static final List<String> STREETS = List.of(
            "Cinder Row",
            "Kiln Road",
            "Sluice Lane",
            "Bridge End",
            "Harbour Road",
            "Saddler Court",
            "Millpond",
            "Rope Walk",
            "Weir Lane",
            "Foxglove Way",
            "Glasshouse Street",
            "Mill Rise",
            "Park Row",
            "Lantern Street",
            "Orchard Row",
            "Chandler Street",
            "Bell Yard",
            "Tanner Row",
            "Aster Close");

    /** A courier and where they really are. */
    private static final class Person {

        private final String id;
        private final Vehicle vehicle;
        private final int capacity;
        private Point place;
        private String goal = "";
        private List<Point> line = List.of();
        private Instant left = Instant.EPOCH;
        private Instant arrives = Instant.EPOCH;
        private Instant leaves = Instant.MAX;
        private Instant silentUntil = Instant.EPOCH;
        private long offer;
        private Instant answersAt = Instant.MAX;

        private Person(String id, Vehicle vehicle, int capacity, Point place) {
            this.id = id;
            this.vehicle = vehicle;
            this.capacity = capacity;
            this.place = place;
        }
    }

    private final Server server = new Server();
    private final Random random = new Random();
    private final RoadMap map = RoadMap.ljubljana();
    private final TravelTimes travel = new RoadTimes(map, 500);
    private final City city = City.of(map, SHOPS, 1);
    private final Map<String, Person> people = new HashMap<>();
    private final Map<Long, Instant> readyAt = new HashMap<>();
    private final int secondsBetween;
    private Instant nextOrder = Instant.EPOCH;
    private int orders;

    private Live(int couriers, int secondsBetween) {
        this.secondsBetween = secondsBetween;
        Random same = new Random(4);
        for (int i = 1; i <= couriers; i++) {
            Vehicle vehicle = i % 5 == 0 ? Vehicle.CAR : i % 3 == 0 ? Vehicle.BIKE : Vehicle.SCOOTER;
            int capacity = switch (vehicle) {
                case BIKE -> 4;
                case SCOOTER -> 6;
                case CAR -> 12;
            };
            String id = "K-%02d".formatted(i);
            people.put(
                    id,
                    new Person(
                            id,
                            vehicle,
                            capacity,
                            city.homes().get(same.nextInt(city.homes().size()))));
        }
    }

    public static void main(String[] args) throws InterruptedException {
        int couriers = args.length > 0 ? Integer.parseInt(args[0]) : 16;
        int secondsBetween = args.length > 1 ? Integer.parseInt(args[1]) : 60;
        System.out.printf("%d couriers, an order every %d seconds or so%n", couriers, secondsBetween);
        Live live = new Live(couriers, secondsBetween);
        boolean isOpen = false;
        while (true) {
            try {
                if (!isOpen) {
                    live.open();
                    isOpen = true;
                }
                live.step();
            } catch (IOException e) {
                // The city waits until the server is back.
                System.out.println("No answer: " + e);
            }
            Thread.sleep(STEP);
        }
    }

    private void open() throws IOException, InterruptedException {
        JsonNode board = server.get("/v1/board").body();
        for (JsonNode courier : board.path("couriers").values()) {
            Person person = people.get(courier.path("id").asString());
            if (person != null && !courier.path("position").isNull()) {
                person.place = place(courier.path("position"));
            }
        }
        for (Person person : people.values()) {
            server.post(
                    "/v1/couriers",
                    Map.of("id", person.id, "vehicle", person.vehicle.name(), "capacity", person.capacity));
        }
        tellPlaces(Instant.now());
        startShifts();
        if (board.path("orders").isEmpty()) {
            for (int i = 0; i < people.size() / 2; i++) {
                order(Instant.now());
            }
        }
    }

    private void startShifts() throws IOException, InterruptedException {
        for (Person person : people.values()) {
            server.post(
                    "/v1/couriers/" + person.id + "/start-shift",
                    Map.of("endsAt", Instant.now().plus(SHIFT).toString()));
        }
    }

    private void step() throws IOException, InterruptedException {
        Instant now = Instant.now();
        if (now.isAfter(nextOrder)) {
            if (!nextOrder.equals(Instant.EPOCH)) {
                order(now);
            }
            nextOrder = now.plusMillis((long) (-Math.log(1 - random.nextDouble()) * secondsBetween * 1000));
        }
        JsonNode board = server.get("/v1/board").body();
        for (JsonNode order : board.path("orders").values()) {
            // Some kitchens are late, and the courier finds out at the counter.
            readyAt.computeIfAbsent(order.path("id").asLong(), _ -> {
                Instant promised = Instant.parse(order.path("readyAt").asString());
                return random.nextInt(100) < 15 ? promised.plusSeconds(random.nextInt(400)) : promised;
            });
        }
        boolean isShiftOver = false;
        for (JsonNode courier : board.path("couriers").values()) {
            Person person = people.get(courier.path("id").asString());
            if (person != null) {
                answer(person, courier.path("offer"), now);
                move(person, courier.path("stops").path(0), now);
                isShiftOver |= courier.path("shiftEndsAt").isNull()
                        || Instant.parse(courier.path("shiftEndsAt").asString()).isBefore(now.plus(SHIFT.dividedBy(2)));
            }
        }
        if (isShiftOver || board.path("couriers").isEmpty()) {
            startShifts();
        }
        tellPlaces(now);
    }

    /** Nearly always yes, after some seconds. Sometimes no, and sometimes nothing at all. */
    private void answer(Person person, JsonNode offer, Instant now) throws IOException, InterruptedException {
        if (offer.isNull() || person.silentUntil.isAfter(now)) {
            return;
        }
        long id = offer.path("id").asLong();
        if (id != person.offer) {
            person.offer = id;
            person.answersAt = random.nextInt(100) < 2 ? Instant.MAX : now.plusSeconds(3 + random.nextInt(12));
        }
        if (now.isAfter(person.answersAt)) {
            person.answersAt = Instant.MAX;
            boolean isWanted = random.nextInt(100) >= 6;
            server.post(
                    "/v1/offers/" + id + (isWanted ? "/accept" : "/reject"),
                    isWanted ? Map.of("courierId", person.id) : Map.of("courierId", person.id, "note", "Too far"));
        }
    }

    private void move(Person person, JsonNode stop, Instant now) throws IOException, InterruptedException {
        if (stop.isMissingNode()) {
            // Whoever has nothing to do any more stays where that was heard.
            person.place = along(person, now);
            person.goal = "";
            person.line = List.of();
            return;
        }
        long order = stop.path("orderId").asLong();
        boolean isPickup = stop.path("kind").asString().equals("PICKUP");
        String goal = order + stop.path("kind").asString();
        if (!goal.equals(person.goal)) {
            person.place = along(person, now);
            TravelTimes.Path path = travel.path(person.vehicle, person.place, place(stop));
            double luck = Math.clamp(Math.exp(random.nextGaussian() * 0.18 + 0.04), 0.7, 2.2);
            person.goal = goal;
            person.line = path.line();
            person.left = now;
            person.arrives = now.plusMillis(Math.round(path.leg().seconds() * 1000 * luck));
            person.leaves = Instant.MAX;
        }
        person.place = along(person, now);
        if (now.isBefore(person.arrives)) {
            return;
        }
        if (person.leaves.equals(Instant.MAX)) {
            Instant opens = isPickup ? readyAt.getOrDefault(order, now) : now;
            person.leaves = (opens.isAfter(now) ? opens : now).plus(Timetable.AT_A_STOP);
        }
        if (now.isAfter(person.leaves)) {
            // Whatever the answer is, the next board says what to do then.
            server.post(
                    "/v1/orders/" + order + (isPickup ? "/picked-up" : "/delivered"), Map.of("courierId", person.id));
        }
    }

    private void tellPlaces(Instant now) throws IOException, InterruptedException {
        List<Map<String, Object>> positions = new ArrayList<>();
        for (Person person : people.values()) {
            if (person.silentUntil.isAfter(now)) {
                continue;
            }
            // About once in an hour for each. Some of them are silent for so long that they lose their orders.
            if (random.nextInt(1800) == 0) {
                person.silentUntil = now.plusSeconds(90 + random.nextInt(180));
            }
            positions.add(Map.of(
                    "courierId", person.id,
                    "at", now.toString(),
                    "latitude", person.place.latitude(),
                    "longitude", person.place.longitude()));
        }
        if (!positions.isEmpty()) {
            server.post("/v1/positions", Map.of("positions", positions));
        }
    }

    private void order(Instant now) throws IOException, InterruptedException {
        int shop = random.nextInt(city.shops().size());
        Point from = city.shops().get(shop);
        Point to;
        do {
            to = city.homes().get(random.nextInt(city.homes().size()));
        } while (from.metersTo(to) > 2_500);
        Instant ready = now.plusSeconds(240 + random.nextInt(480));
        server.post(
                "/v1/orders",
                Map.of(
                        "reference", "demo-%d-%d".formatted(now.toEpochMilli(), ++orders),
                        "pickup", place(SHOP_NAMES.get(shop % SHOP_NAMES.size()), from),
                        "dropoff",
                                place(1 + random.nextInt(110) + " " + STREETS.get(random.nextInt(STREETS.size())), to),
                        "size", 1 + (int) Math.min(5, Math.abs(random.nextGaussian()) * 2),
                        "readyAt", ready.toString(),
                        "dueFrom", now.toString(),
                        "dueUntil",
                                ready.plusSeconds(1500 + 300L * random.nextInt(4))
                                        .toString()));
    }

    private static Map<String, Object> place(String name, Point point) {
        return Map.of("name", name, "latitude", point.latitude(), "longitude", point.longitude());
    }

    private static Point place(JsonNode node) {
        return new Point(
                node.path("latitude").asDouble(), node.path("longitude").asDouble());
    }

    private static Point along(Person person, Instant now) {
        long all = Duration.between(person.left, person.arrives).toMillis();
        return person.line.isEmpty()
                ? person.place
                : Rider.along(
                        person.line,
                        all <= 0
                                ? 1
                                : Math.clamp(
                                        (double) Duration.between(person.left, now)
                                                        .toMillis()
                                                / all,
                                        0,
                                        1));
    }
}
