package dev.kerbline.geo;

import dev.kerbline.domain.Point;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * The streets of a city, as scripts/roads/build.py writes them.
 *
 * @param source where the data is from. Whoever shows the map has to show this too
 * @param junctions how many there are. They have the numbers from 0 on
 */
public record RoadMap(String source, int junctions, List<Road> roads) {

    private static final String FORMAT = "kerbline-roads 1";
    private static final double UNIT = 1e-6;

    /** What a street is, from the point of view of somebody in a hurry. */
    public enum Kind {
        MOTORWAY,
        TRUNK,
        PRIMARY,
        SECONDARY,
        TERTIARY,
        UNCLASSIFIED,
        RESIDENTIAL,
        LIVING_STREET,
        SERVICE,
        CYCLEWAY,
        PEDESTRIAN,
        TRACK,
        PATH
    }

    /**
     * The piece of a street between two junctions.
     *
     * @param line all points from the first junction to the second one
     */
    public record Road(
            int from,
            int to,
            Kind kind,
            boolean motorThere,
            boolean motorBack,
            boolean bikeThere,
            boolean bikeBack,
            List<Point> line) {

        public Road {
            line = List.copyOf(line);
            if (line.size() < 2) {
                throw new IllegalArgumentException("A road has two ends");
            }
        }
    }

    public RoadMap {
        roads = List.copyOf(roads);
        for (Road road : roads) {
            if (road.from() < 0 || road.from() >= junctions || road.to() < 0 || road.to() >= junctions) {
                throw new IllegalArgumentException("A road begins or ends at a junction that does not exist");
            }
        }
    }

    /** The city that comes with the program. */
    public static RoadMap ljubljana() {
        try (InputStream file = RoadMap.class.getResourceAsStream("/maps/ljubljana.roads.gz")) {
            return read(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads a packed road file. */
    public static RoadMap read(InputStream packed) throws IOException {
        BufferedReader lines =
                new BufferedReader(new InputStreamReader(new GZIPInputStream(packed), StandardCharsets.UTF_8));
        if (!FORMAT.equals(lines.readLine())) {
            throw new IOException("This is not a road file of the version " + FORMAT);
        }
        String source = line(lines);
        try {
            int[][] places = new int[Integer.parseInt(line(lines))][];
            for (int i = 0; i < places.length; i++) {
                String[] parts = line(lines).split(" ", -1);
                places[i] = new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
            }
            int count = Integer.parseInt(line(lines));
            List<Road> roads = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                roads.add(road(line(lines).split(" ", -1), places));
            }
            return new RoadMap(source, places.length, roads);
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            throw new IOException("The road file is broken", e);
        }
    }

    private static String line(BufferedReader lines) throws IOException {
        String line = lines.readLine();
        if (line == null) {
            throw new IOException("The road file ends too early");
        }
        return line;
    }

    private static Road road(String[] parts, int[][] places) {
        int from = Integer.parseInt(parts[0]);
        int to = Integer.parseInt(parts[1]);
        int access = Integer.parseInt(parts[3]);
        List<Point> line = new ArrayList<>();
        int latitude = places[from][0];
        int longitude = places[from][1];
        line.add(point(latitude, longitude));
        for (int i = 4; i < parts.length; i += 2) {
            latitude += Integer.parseInt(parts[i]);
            longitude += Integer.parseInt(parts[i + 1]);
            line.add(point(latitude, longitude));
        }
        line.add(point(places[to][0], places[to][1]));
        return new Road(
                from,
                to,
                Kind.valueOf(parts[2].toUpperCase(Locale.ROOT)),
                (access & 1) != 0,
                (access & 2) != 0,
                (access & 4) != 0,
                (access & 8) != 0,
                line);
    }

    private static Point point(int latitude, int longitude) {
        return new Point(latitude * UNIT, longitude * UNIT);
    }
}
