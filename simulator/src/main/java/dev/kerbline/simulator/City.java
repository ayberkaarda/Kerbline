package dev.kerbline.simulator;

import dev.kerbline.domain.Point;
import dev.kerbline.geo.RoadMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Where the shops and the homes of the invented days are. */
record City(List<Point> shops, List<Point> homes) {

    private static final Point CENTER = new Point(46.0520, 14.5060);
    private static final double SHOPS_WITHIN = 1_600;
    private static final double HOMES_WITHIN = 3_800;

    static City of(RoadMap map, int shops, long seed) {
        List<Point> streets = new ArrayList<>();
        List<Point> homes = new ArrayList<>();
        for (RoadMap.Road road : map.roads()) {
            Point place = road.line().get(road.line().size() / 2);
            boolean canStop = road.motorThere() && road.bikeThere();
            switch (road.kind()) {
                case SECONDARY, TERTIARY, UNCLASSIFIED, LIVING_STREET -> {
                    if (canStop && place.metersTo(CENTER) < SHOPS_WITHIN) {
                        streets.add(place);
                    }
                }
                case RESIDENTIAL -> {
                    if (canStop && place.metersTo(CENTER) < HOMES_WITHIN) {
                        homes.add(place);
                    }
                }
                default -> {}
            }
        }
        Random random = new Random(seed);
        List<Point> chosen = new ArrayList<>();
        while (chosen.size() < shops) {
            chosen.add(streets.get(random.nextInt(streets.size())));
        }
        return new City(List.copyOf(chosen), List.copyOf(homes));
    }
}
