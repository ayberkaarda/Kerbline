package dev.kerbline.geo;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.RoadMap.Kind;
import dev.kerbline.geo.RoadMap.Road;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;

/**
 * The streets that one kind of vehicle may use, with the time that it needs for them. Only the part of the city where
 * everybody can get from everywhere to everywhere belongs to it.
 */
final class RoadNetwork {

    /** Whoever is farther away from any street is not on this map. */
    static final double OFF_THE_MAP = 500;

    /** From the street to the door. */
    private static final double WALKING = 1.4;

    private static final double CELL_DEGREES = 0.0015;

    private static final double NEAR_A_POLE = 85;
    private static final double METERS_PER_DEGREE = new Point(0, 0).metersTo(new Point(1, 0));
    private static final int UNREACHABLE = Integer.MAX_VALUE;

    /** A place on a street. */
    record OnRoad(int road, Point place, double metersFromStart, double metersToStreet) {}

    /** How long it takes from each junction to one place, in milliseconds, and how far it is. */
    static final class Tree {

        private final OnRoad to;
        private final int[] millis;
        private final int[] decimeters;

        private Tree(OnRoad to, int[] millis, int[] decimeters) {
            this.to = to;
            this.millis = millis;
            this.decimeters = decimeters;
        }
    }

    /** A way through the city. */
    record Way(long millis, double meters, List<Point> line) {}

    private record Segment(int road, int index) {}

    private record Queued(int junction, long key, long millis) {}

    /** The last road before a junction, and where it began. */
    private record Step(int before, int road, boolean there) {}

    private record Cost(long millis, double meters) {}

    private final List<Road> roads;
    private final Point[] junctions;
    private final double[] meters;
    private final double[] speeds;
    private final double fastest;
    private final Arcs leaving;
    private final Arcs arriving;
    private final Map<Long, List<Segment>> cells = new HashMap<>();

    RoadNetwork(RoadMap map, Vehicle vehicle) {
        boolean isBike = vehicle == Vehicle.BIKE;
        List<Road> open = new ArrayList<>();
        for (Road road : map.roads()) {
            boolean there = isBike ? road.bikeThere() : road.motorThere();
            boolean back = isBike ? road.bikeBack() : road.motorBack();
            if ((there || back) && speed(vehicle, road.kind()) > 0) {
                // From here on the two directions are those of this vehicle.
                open.add(new Road(road.from(), road.to(), road.kind(), there, back, there, back, road.line()));
            }
        }
        BitSet inside = connected(map.junctions(), open);
        this.roads = open.stream()
                .filter(road -> inside.get(road.from()) && inside.get(road.to()))
                .toList();
        if (roads.isEmpty()) {
            throw new IllegalArgumentException("Nobody can ride a %s on this map".formatted(vehicle));
        }
        this.junctions = new Point[map.junctions()];
        this.meters = new double[roads.size()];
        this.speeds = new double[roads.size()];
        for (int i = 0; i < roads.size(); i++) {
            Road road = roads.get(i);
            junctions[road.from()] = road.line().getFirst();
            junctions[road.to()] = road.line().getLast();
            meters[i] = length(road.line());
            speeds[i] = speed(vehicle, road.kind());
            for (int k = 0; k + 1 < road.line().size(); k++) {
                index(new Segment(i, k), road.line().get(k), road.line().get(k + 1));
            }
        }
        this.fastest = Arrays.stream(speeds).max().orElseThrow();
        this.leaving = new Arcs(map.junctions(), roads, true);
        this.arriving = new Arcs(map.junctions(), roads, false);
    }

    /** Meters per second, with lights, corners and other people. 0 if it may not ride there at all. */
    private static double speed(Vehicle vehicle, Kind kind) {
        return switch (vehicle) {
            case BIKE ->
                switch (kind) {
                    case MOTORWAY, TRUNK -> 0;
                    case PRIMARY, SECONDARY, TERTIARY, CYCLEWAY -> 5;
                    case UNCLASSIFIED, RESIDENTIAL -> 4.6;
                    case LIVING_STREET, SERVICE, PATH -> 3.8;
                    case PEDESTRIAN, TRACK -> 2.8;
                };
            case SCOOTER ->
                switch (kind) {
                    case MOTORWAY, TRUNK -> 0;
                    case PRIMARY -> 9;
                    case SECONDARY -> 8.5;
                    case TERTIARY -> 7.8;
                    case UNCLASSIFIED -> 7.2;
                    case RESIDENTIAL -> 6;
                    case LIVING_STREET, SERVICE -> 3.5;
                    case CYCLEWAY, PEDESTRIAN, TRACK, PATH -> 0;
                };
            case CAR ->
                switch (kind) {
                    case MOTORWAY -> 22;
                    case TRUNK -> 16;
                    case PRIMARY -> 9;
                    case SECONDARY -> 8.2;
                    case TERTIARY -> 7.5;
                    case UNCLASSIFIED -> 7;
                    case RESIDENTIAL -> 5.6;
                    case LIVING_STREET, SERVICE -> 3;
                    case CYCLEWAY, PEDESTRIAN, TRACK, PATH -> 0;
                };
        };
    }

    /** The arcs of all junctions in one direction: those of junction j are from first[j] to first[j + 1]. */
    private static final class Arcs {

        private final int[] first;
        private final int[] end;
        private final int[] road;
        private final boolean[] there;

        Arcs(int junctions, List<Road> roads, boolean leaving) {
            this.first = new int[junctions + 1];
            for (Road road : roads) {
                if (road.motorThere()) {
                    first[(leaving ? road.from() : road.to()) + 1]++;
                }
                if (road.motorBack()) {
                    first[(leaving ? road.to() : road.from()) + 1]++;
                }
            }
            Arrays.parallelPrefix(first, Integer::sum);
            int[] next = first.clone();
            this.end = new int[first[junctions]];
            this.road = new int[end.length];
            this.there = new boolean[end.length];
            for (int i = 0; i < roads.size(); i++) {
                Road each = roads.get(i);
                if (each.motorThere()) {
                    add(next, leaving ? each.from() : each.to(), leaving ? each.to() : each.from(), i, true);
                }
                if (each.motorBack()) {
                    add(next, leaving ? each.to() : each.from(), leaving ? each.from() : each.to(), i, false);
                }
            }
        }

        private void add(int[] next, int at, int to, int number, boolean isThere) {
            int arc = next[at]++;
            end[arc] = to;
            road[arc] = number;
            there[arc] = isThere;
        }

        BitSet reachable(int start) {
            BitSet seen = new BitSet();
            seen.set(start);
            ArrayDeque<Integer> open = new ArrayDeque<>(List.of(start));
            while (!open.isEmpty()) {
                int junction = open.remove();
                for (int arc = first[junction]; arc < first[junction + 1]; arc++) {
                    if (!seen.get(end[arc])) {
                        seen.set(end[arc]);
                        open.add(end[arc]);
                    }
                }
            }
            return seen;
        }
    }

    /** The largest group of junctions that can all reach each other. */
    private static BitSet connected(int junctions, List<Road> roads) {
        Arcs leaving = new Arcs(junctions, roads, true);
        Arcs arriving = new Arcs(junctions, roads, false);
        BitSet best = new BitSet();
        BitSet done = new BitSet();
        for (int start = 0; start < junctions && junctions - done.cardinality() > best.cardinality(); start++) {
            if (!done.get(start)) {
                BitSet group = leaving.reachable(start);
                group.and(arriving.reachable(start));
                done.or(group);
                if (group.cardinality() > best.cardinality()) {
                    best = group;
                }
            }
        }
        return best;
    }

    private static double length(List<Point> line) {
        double meters = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            meters += line.get(i).metersTo(line.get(i + 1));
        }
        return meters;
    }

    private static int cell(double degrees) {
        return (int) Math.floor(degrees / CELL_DEGREES);
    }

    private static long cell(int row, int column) {
        return ((long) row << 32) | (column & 0xffffffffL);
    }

    private void index(Segment segment, Point a, Point b) {
        for (int row = cell(Math.min(a.latitude(), b.latitude()));
                row <= cell(Math.max(a.latitude(), b.latitude()));
                row++) {
            for (int column = cell(Math.min(a.longitude(), b.longitude()));
                    column <= cell(Math.max(a.longitude(), b.longitude()));
                    column++) {
                cells.computeIfAbsent(cell(row, column), _ -> new ArrayList<>()).add(segment);
            }
        }
    }

    /** The nearest place on a street, if there is one near enough. */
    Optional<OnRoad> snap(Point place) {
        if (Math.abs(place.latitude()) > NEAR_A_POLE) {
            // The rings would become so narrow that the search has no end, and there are no streets.
            return Optional.empty();
        }
        int row = cell(place.latitude());
        int column = cell(place.longitude());
        double narrow = Math.cos(Math.toRadians(place.latitude()));
        // One degree of longitude is a little shorter at the side of the ring that is nearer to the pole.
        double cellMeters = CELL_DEGREES * METERS_PER_DEGREE * narrow * 0.99;
        Segment best = null;
        double nearest = OFF_THE_MAP;
        // Whatever is in a ring or outside of it is at least as far away as the rings inside of it are wide.
        for (int ring = 0; (ring - 1) * cellMeters <= nearest; ring++) {
            for (int i = -ring; i <= ring; i++) {
                int step = Math.abs(i) == ring ? 1 : 2 * ring;
                for (int k = -ring; k <= ring; k += step) {
                    for (Segment segment : cells.getOrDefault(cell(row + i, column + k), List.of())) {
                        double meters = metersTo(segment, place, narrow);
                        if (meters < nearest) {
                            best = segment;
                            nearest = meters;
                        }
                    }
                }
            }
        }
        return best == null ? Optional.empty() : Optional.of(onRoad(best, place, narrow));
    }

    /** Where on a segment the place is, from 0 to 1. The earth is flat enough for that within a city. */
    private static double share(Point a, Point b, Point place, double narrow) {
        double x = (b.longitude() - a.longitude()) * narrow;
        double y = b.latitude() - a.latitude();
        double square = x * x + y * y;
        double along = (place.longitude() - a.longitude()) * narrow * x + (place.latitude() - a.latitude()) * y;
        return square == 0 ? 0 : Math.clamp(along / square, 0, 1);
    }

    private double metersTo(Segment segment, Point place, double narrow) {
        List<Point> line = roads.get(segment.road()).line();
        Point a = line.get(segment.index());
        Point b = line.get(segment.index() + 1);
        double share = share(a, b, place, narrow);
        double x = (a.longitude() + share * (b.longitude() - a.longitude()) - place.longitude()) * narrow;
        double y = a.latitude() + share * (b.latitude() - a.latitude()) - place.latitude();
        return Math.sqrt(x * x + y * y) * METERS_PER_DEGREE;
    }

    private OnRoad onRoad(Segment segment, Point place, double narrow) {
        List<Point> line = roads.get(segment.road()).line();
        Point a = line.get(segment.index());
        Point b = line.get(segment.index() + 1);
        double share = share(a, b, place, narrow);
        Point on = new Point(
                a.latitude() + share * (b.latitude() - a.latitude()),
                a.longitude() + share * (b.longitude() - a.longitude()));
        double before = length(line.subList(0, segment.index() + 1)) + a.metersTo(on);
        return new OnRoad(segment.road(), on, Math.min(before, meters[segment.road()]), place.metersTo(on));
    }

    private long millis(double onRoad, int road) {
        return Math.round(onRoad / speeds[road] * 1000);
    }

    private static long walk(OnRoad place) {
        return Math.round(place.metersToStreet() / WALKING * 1000);
    }

    /** From all junctions to one place at once: Dijkstra's algorithm, against the direction of the streets. */
    Tree to(OnRoad to) {
        int[] millis = new int[junctions.length];
        int[] decimeters = new int[junctions.length];
        Arrays.fill(millis, UNREACHABLE);
        PriorityQueue<Queued> open = queue();
        Road last = roads.get(to.road());
        if (last.motorThere()) {
            begin(open, millis, decimeters, last.from(), to.metersFromStart(), to.road());
        }
        if (last.motorBack()) {
            begin(open, millis, decimeters, last.to(), meters[to.road()] - to.metersFromStart(), to.road());
        }
        while (!open.isEmpty()) {
            Queued next = open.remove();
            int junction = next.junction();
            if (next.millis() > millis[junction]) {
                continue;
            }
            for (int arc = arriving.first[junction]; arc < arriving.first[junction + 1]; arc++) {
                int road = arriving.road[arc];
                int before = arriving.end[arc];
                int time = Math.toIntExact(next.millis() + millis(meters[road], road));
                if (time < millis[before]) {
                    millis[before] = time;
                    decimeters[before] = decimeters[junction] + (int) Math.round(meters[road] * 10);
                    open.add(new Queued(before, time, time));
                }
            }
        }
        return new Tree(to, millis, decimeters);
    }

    private void begin(
            PriorityQueue<Queued> open, int[] millis, int[] decimeters, int junction, double onRoad, int road) {
        int time = Math.toIntExact(millis(onRoad, road));
        if (time < millis[junction]) {
            millis[junction] = time;
            decimeters[junction] = (int) Math.round(onRoad * 10);
            open.add(new Queued(junction, time, time));
        }
    }

    private static PriorityQueue<Queued> queue() {
        return new PriorityQueue<>((a, b) -> Long.compare(a.key(), b.key()));
    }

    /** Looks up a ride in the tree of its end. */
    TravelTimes.Leg leg(OnRoad from, Tree tree) {
        Road first = roads.get(from.road());
        double rest = meters[from.road()] - from.metersFromStart();
        Cost best = direct(from, tree.to);
        if (first.motorThere()) {
            best = cheaper(best, cost(rest, from.road(), first.to(), tree));
        }
        if (first.motorBack()) {
            best = cheaper(best, cost(from.metersFromStart(), from.road(), first.from(), tree));
        }
        if (best == null) {
            throw new IllegalStateException("There is no way, although everything is connected");
        }
        return leg(best.millis() + walk(from) + walk(tree.to), best.meters());
    }

    static TravelTimes.Leg leg(long millis, double meters) {
        return new TravelTimes.Leg((int) Math.ceilDiv(millis, 1000L), (int) Math.round(meters));
    }

    private Cost cost(double onRoad, int road, int junction, Tree tree) {
        return new Cost(millis(onRoad, road) + tree.millis[junction], onRoad + tree.decimeters[junction] / 10.0);
    }

    private static Cost cheaper(Cost a, Cost b) {
        return a == null || b.millis() < a.millis() ? b : a;
    }

    /** Along one street, without any junction. Null if that is not allowed. */
    private Cost direct(OnRoad from, OnRoad to) {
        if (from.road() != to.road()) {
            return null;
        }
        double along = to.metersFromStart() - from.metersFromStart();
        Road road = roads.get(from.road());
        boolean isOpen = along == 0 || (along > 0 ? road.motorThere() : road.motorBack());
        return isOpen ? new Cost(millis(Math.abs(along), from.road()), Math.abs(along)) : null;
    }

    /**
     * The fastest way between two places, with the line to draw: the A* algorithm. It looks first where the straight
     * line to the end is short, and needs only a part of the city for that.
     */
    Way way(OnRoad from, OnRoad to) {
        Map<Integer, Step> arrivedBy = new HashMap<>();
        Map<Integer, Long> millis = new HashMap<>();
        PriorityQueue<Queued> open = queue();
        Road first = roads.get(from.road());
        Road last = roads.get(to.road());
        double rest = meters[from.road()] - from.metersFromStart();
        if (first.motorThere()) {
            reach(open, millis, first.to(), millis(rest, from.road()), to);
        }
        if (first.motorBack()) {
            reach(open, millis, first.from(), millis(from.metersFromStart(), from.road()), to);
        }
        Cost direct = direct(from, to);
        long best = direct == null ? Long.MAX_VALUE : direct.millis();
        int lastJunction = -1;
        boolean endsThere = true;
        while (!open.isEmpty() && open.peek().key() < best) {
            Queued next = open.remove();
            int junction = next.junction();
            if (next.millis() > millis.get(junction)) {
                continue;
            }
            if (junction == last.from() && last.motorThere()) {
                long time = next.millis() + millis(to.metersFromStart(), to.road());
                if (time < best) {
                    best = time;
                    lastJunction = junction;
                    endsThere = true;
                }
            }
            if (junction == last.to() && last.motorBack()) {
                long time = next.millis() + millis(meters[to.road()] - to.metersFromStart(), to.road());
                if (time < best) {
                    best = time;
                    lastJunction = junction;
                    endsThere = false;
                }
            }
            for (int arc = leaving.first[junction]; arc < leaving.first[junction + 1]; arc++) {
                int road = leaving.road[arc];
                if (reach(open, millis, leaving.end[arc], next.millis() + millis(meters[road], road), to)) {
                    arrivedBy.put(leaving.end[arc], new Step(junction, road, leaving.there[arc]));
                }
            }
        }
        if (best == Long.MAX_VALUE) {
            throw new IllegalStateException("There is no way, although everything is connected");
        }
        List<Point> line = lastJunction < 0
                ? part(from.road(), from.metersFromStart(), to.metersFromStart(), from.place(), to.place())
                : line(from, to, lastJunction, endsThere, arrivedBy);
        return new Way(best + walk(from) + walk(to), length(line), line);
    }

    private boolean reach(PriorityQueue<Queued> open, Map<Integer, Long> millis, int junction, long time, OnRoad to) {
        Long before = millis.get(junction);
        if (before != null && before <= time) {
            return false;
        }
        millis.put(junction, time);
        // Less than the truth in any case. Each road may be rounded by half a millisecond, so it is a little less.
        long atLeast = (long) (junctions[junction].metersTo(to.place()) / fastest * 995);
        open.add(new Queued(junction, time + atLeast, time));
        return true;
    }

    /** Follows the steps back from the end to the start. */
    private List<Point> line(
            OnRoad from, OnRoad to, int lastJunction, boolean endsThere, Map<Integer, Step> arrivedBy) {
        List<List<Point>> pieces = new ArrayList<>();
        pieces.add(part(
                to.road(),
                endsThere ? 0 : meters[to.road()],
                to.metersFromStart(),
                junctions[lastJunction],
                to.place()));
        int junction = lastJunction;
        for (Step step = arrivedBy.get(junction); step != null; step = arrivedBy.get(junction)) {
            List<Point> road = roads.get(step.road()).line();
            pieces.add(step.there() ? road : road.reversed());
            junction = step.before();
        }
        Road first = roads.get(from.road());
        double rest = meters[from.road()] - from.metersFromStart();
        // Both only if the road ends where it begins. Then the shorter side was taken.
        boolean canStartThere = junction == first.to() && first.motorThere();
        boolean canStartBack = junction == first.from() && first.motorBack();
        boolean startsThere = canStartThere && !(canStartBack && from.metersFromStart() < rest);
        pieces.add(part(
                from.road(),
                from.metersFromStart(),
                startsThere ? meters[from.road()] : 0,
                from.place(),
                junctions[junction]));
        List<Point> line = new ArrayList<>();
        for (List<Point> piece : pieces.reversed()) {
            for (Point point : piece) {
                if (line.isEmpty() || !line.getLast().equals(point)) {
                    line.add(point);
                }
            }
        }
        return line;
    }

    /** A part of a road between two places on it, in the direction from the first to the second. */
    private List<Point> part(int road, double start, double end, Point first, Point last) {
        List<Point> between = new ArrayList<>();
        List<Point> line = roads.get(road).line();
        double at = 0;
        for (int i = 0; i < line.size(); i++) {
            at += i == 0 ? 0 : line.get(i - 1).metersTo(line.get(i));
            if (at > Math.min(start, end) && at < Math.max(start, end)) {
                between.add(line.get(i));
            }
        }
        List<Point> part = new ArrayList<>();
        part.add(first);
        part.addAll(start <= end ? between : between.reversed());
        part.add(last);
        return part;
    }
}
