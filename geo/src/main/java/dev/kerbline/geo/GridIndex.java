package dev.kerbline.geo;

import dev.kerbline.domain.Point;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;

/**
 * Finds what is near. The earth is cut into cells of the same size in degrees, and each cell knows who is in it. A
 * search begins in the cell of the place and goes outwards, ring by ring, until nobody outside can be nearer.
 *
 * <p>It does not look across the 180th meridian, and it is not safe for several threads.
 */
public final class GridIndex<K extends Comparable<K>> {

    /** Somebody, and how far away. */
    public record Neighbour<K>(K key, Point place, double meters) {}

    private record Cell(int row, int column) {}

    /** Nearer to a pole, a cell would go around half of the earth. */
    private static final double NEAR_A_POLE = 85;

    private static final double METERS_PER_DEGREE = new Point(0, 0).metersTo(new Point(1, 0));

    private final double cellLatitude;
    private final double cellLongitude;
    private final Map<Cell, Map<K, Point>> cells = new HashMap<>();
    private final Map<K, Point> places = new HashMap<>();

    /**
     * An empty index.
     *
     * @param cellMeters the size of a cell. Good is a size with a few entries in each of them
     * @param latitude where cells are as wide as they are high. Answers are right everywhere, but found faster there
     */
    public GridIndex(double cellMeters, double latitude) {
        if (!(cellMeters >= 1) || !(Math.abs(latitude) <= 90)) {
            throw new IllegalArgumentException("No grid of %s m at %s degrees".formatted(cellMeters, latitude));
        }
        this.cellLatitude = cellMeters / METERS_PER_DEGREE;
        this.cellLongitude = cellLatitude / Math.cos(Math.toRadians(Math.min(Math.abs(latitude), NEAR_A_POLE)));
    }

    public int size() {
        return places.size();
    }

    /** Adds somebody, or moves them. */
    public void put(K key, Point place) {
        Point before = places.put(key, place);
        Cell cell = cell(place);
        if (before != null) {
            Cell old = cell(before);
            if (!old.equals(cell)) {
                leave(old, key);
            }
        }
        cells.computeIfAbsent(cell, _ -> new HashMap<>()).put(key, place);
    }

    public void remove(K key) {
        Point before = places.remove(key);
        if (before != null) {
            leave(cell(before), key);
        }
    }

    private void leave(Cell cell, K key) {
        Map<K, Point> inside = cells.get(cell);
        inside.remove(key);
        if (inside.isEmpty()) {
            cells.remove(cell);
        }
    }

    private Cell cell(Point place) {
        return new Cell(
                (int) Math.floor(place.latitude() / cellLatitude), (int) Math.floor(place.longitude() / cellLongitude));
    }

    /**
     * Everybody, the nearest first, and by key if they are equally far. Looks only as far as somebody asks. The index
     * must not change meanwhile.
     */
    public Iterable<Neighbour<K>> nearest(Point place) {
        return () -> new Search(place);
    }

    private final class Search implements Iterator<Neighbour<K>> {

        private final Point from;
        private final Cell center;
        private final PriorityQueue<Neighbour<K>> found =
                new PriorityQueue<>(Comparator.comparingDouble((Neighbour<K> neighbour) -> neighbour.meters())
                        .thenComparing(Neighbour::key));
        private int ring = -1;
        private int seen;
        /** Whoever is not found yet is at least that far away. */
        private double border;

        Search(Point from) {
            this.from = from;
            this.center = cell(from);
        }

        @Override
        public boolean hasNext() {
            while (seen < places.size() && (found.isEmpty() || found.peek().meters() >= border)) {
                widen();
            }
            return !found.isEmpty();
        }

        @Override
        public Neighbour<K> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return found.remove();
        }

        private void widen() {
            ring++;
            if (8L * ring > cells.size()) {
                // More empty cells than others: looking at all that are left is less work.
                cells.forEach((cell, inside) -> {
                    if (distance(cell) >= ring) {
                        add(inside);
                    }
                });
                return;
            }
            for (int row = -ring; row <= ring; row++) {
                int step = Math.abs(row) == ring ? 1 : Math.max(1, 2 * ring);
                for (int column = -ring; column <= ring; column += step) {
                    Map<K, Point> inside = cells.get(new Cell(center.row() + row, center.column() + column));
                    if (inside != null) {
                        add(inside);
                    }
                }
            }
            border = metersAround(ring);
        }

        private int distance(Cell cell) {
            return Math.max(Math.abs(cell.row() - center.row()), Math.abs(cell.column() - center.column()));
        }

        private void add(Map<K, Point> inside) {
            inside.forEach((key, place) -> found.add(new Neighbour<>(key, place, from.metersTo(place))));
            seen += inside.size();
        }

        /** How far it is at least to anything outside of so many rings. */
        private double metersAround(int rings) {
            double south = from.latitude() - (center.row() - rings) * cellLatitude;
            double north = (center.row() + rings + 1) * cellLatitude - from.latitude();
            double west = from.longitude() - (center.column() - rings) * cellLongitude;
            double east = (center.column() + rings + 1) * cellLongitude - from.longitude();
            // Meridians come together towards the poles, so the side that is nearer to one counts.
            double steepest =
                    Math.min(90, Math.max(Math.abs(from.latitude() - south), Math.abs(from.latitude() + north)));
            double sideways = 2
                    * Math.toDegrees(Math.asin(Math.cos(Math.toRadians(steepest))
                            * Math.sin(Math.toRadians(Math.min(180, Math.min(west, east)) / 2))));
            // A little less, because of rounding.
            return Math.min(Math.min(south, north), sideways) * METERS_PER_DEGREE * (1 - 1e-9);
        }
    }
}
