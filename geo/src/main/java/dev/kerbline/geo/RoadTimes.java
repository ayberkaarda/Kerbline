package dev.kerbline.geo;

import dev.kerbline.domain.Point;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.RoadNetwork.OnRoad;
import dev.kerbline.geo.RoadNetwork.Tree;
import dev.kerbline.geo.RoadNetwork.Way;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Travel times on the streets of a city.
 *
 * <p>Couriers move all the time, but every ride ends at a stop, and stops stay where they are. So the first question
 * about a stop finds the way from everywhere to it, and all others are looked up.
 *
 * <p>Places that are not on the map get the straight line.
 */
public final class RoadTimes implements TravelTimes {

    private record Goal(Vehicle vehicle, Point place) {}

    private final String source;
    private final Map<Vehicle, RoadNetwork> networks = new EnumMap<>(Vehicle.class);
    private final StraightLine fallback = new StraightLine();
    private final Map<Goal, Optional<Tree>> trees;

    /**
     * Prepares the networks of all vehicles.
     *
     * @param remembered of how many stops the ways are kept. Each needs 8 bytes for every junction of the map
     */
    public RoadTimes(RoadMap map, int remembered) {
        this.source = map.source();
        for (Vehicle vehicle : Vehicle.values()) {
            networks.put(vehicle, new RoadNetwork(map, vehicle));
        }
        this.trees = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Goal, Optional<Tree>> eldest) {
                return size() > remembered;
            }
        };
    }

    @Override
    public String source() {
        return source;
    }

    @Override
    public Leg between(Vehicle vehicle, Point from, Point to) {
        Optional<Tree> tree = tree(new Goal(vehicle, to));
        if (tree.isPresent()) {
            Optional<OnRoad> start = network(vehicle).snap(from);
            if (start.isPresent()) {
                return network(vehicle).leg(start.get(), tree.get());
            }
        }
        return fallback.between(vehicle, from, to);
    }

    @Override
    public Path path(Vehicle vehicle, Point from, Point to) {
        RoadNetwork network = network(vehicle);
        Optional<OnRoad> start = network.snap(from);
        Optional<OnRoad> end = network.snap(to);
        if (start.isEmpty() || end.isEmpty()) {
            return fallback.path(vehicle, from, to);
        }
        Way way = network.way(start.get(), end.get());
        return new Path(RoadNetwork.leg(way.millis(), way.meters()), way.line(), true);
    }

    private RoadNetwork network(Vehicle vehicle) {
        return networks.get(vehicle);
    }

    private Optional<Tree> tree(Goal goal) {
        synchronized (trees) {
            Optional<Tree> known = trees.get(goal);
            if (known != null) {
                return known;
            }
        }
        // Two threads may find the same tree at the same time. That costs less than waiting for each other.
        RoadNetwork network = network(goal.vehicle());
        Optional<Tree> found = network.snap(goal.place()).map(network::to);
        synchronized (trees) {
            trees.put(goal, found);
        }
        return found;
    }
}
