package dev.kerbline.domain;

/** A place on a route where something is taken on board or handed over. */
public record Stop(Kind kind, Order order) {

    /** What happens there. */
    public enum Kind {
        PICKUP,
        DROPOFF
    }

    public static Stop pickup(Order order) {
        return new Stop(Kind.PICKUP, order);
    }

    public static Stop dropoff(Order order) {
        return new Stop(Kind.DROPOFF, order);
    }

    public Point place() {
        return kind == Kind.PICKUP ? order.pickup() : order.dropoff();
    }

    /** How the load on board changes. */
    public int load() {
        return kind == Kind.PICKUP ? order.size() : -order.size();
    }
}
