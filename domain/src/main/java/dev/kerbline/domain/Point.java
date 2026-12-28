package dev.kerbline.domain;

/** A place on the earth, in degrees. */
public record Point(double latitude, double longitude) {

    private static final double EARTH_METERS = 6_371_008.8;

    public Point {
        if (!(Math.abs(latitude) <= 90) || !(Math.abs(longitude) <= 180)) {
            throw new IllegalArgumentException("No such place: %s, %s".formatted(latitude, longitude));
        }
    }

    /** Meters in a straight line. */
    public double metersTo(Point other) {
        double phi1 = Math.toRadians(latitude);
        double phi2 = Math.toRadians(other.latitude);
        double a = Math.sin((phi2 - phi1) / 2);
        double b = Math.sin(Math.toRadians(other.longitude - longitude) / 2);
        double h = a * a + Math.cos(phi1) * Math.cos(phi2) * b * b;
        return 2 * EARTH_METERS * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
