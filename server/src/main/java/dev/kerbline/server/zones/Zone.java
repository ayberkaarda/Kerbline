package dev.kerbline.server.zones;

import dev.kerbline.domain.Point;

/**
 * A square of the city, three kilometers wide. The database gives an order its zone, by the place of the pickup.
 *
 * @param id the row and the column
 */
public record Zone(String id, double south, double west, double north, double east) {

    /** Degrees of latitude. The function {@code zone_of} in the database has the same number. */
    private static final double SIZE = 0.027;

    public static Zone of(String id) {
        int colon = id.indexOf(':');
        int row = Integer.parseInt(id.substring(0, colon));
        int column = Integer.parseInt(id.substring(colon + 1));
        double width = SIZE / Math.cos(Math.toRadians((row + 0.5) * SIZE));
        return new Zone(id, row * SIZE, column * width, (row + 1) * SIZE, (column + 1) * width);
    }

    /** How far a place is from the border. Nothing if it is inside. */
    public double metersTo(Point place) {
        return place.metersTo(
                new Point(Math.clamp(place.latitude(), south, north), Math.clamp(place.longitude(), west, east)));
    }
}
