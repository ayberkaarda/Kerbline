package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Who has which order, and in which order the stops are made. */
@Repository
class RouteStore {

    /** Why an assignment is over. */
    enum Ending {
        DELIVERED,
        CANCELLED,
        SHIFT_ENDED,
        /** The courier does not want it. */
        REJECTED,
        /** The courier has not answered. */
        EXPIRED,
        /** The courier wanted it at first. */
        GIVEN_BACK,
        /** Nobody knows where the courier is. */
        COURIER_LOST,
        /** The courier would come too late, and somebody else would not. */
        FELL_BEHIND,
        /** A dispatcher took it away. */
        UNASSIGNED
    }

    /** Who has an order. */
    record Holding(long orderId, String courierId, boolean pinned) {}

    private record StopRow(String courierId, long orderId, Stop.Kind kind) {}

    private final JdbcClient jdbc;
    private final OrderStore orders;

    RouteStore(JdbcClient jdbc, OrderStore orders) {
        this.jdbc = jdbc;
        this.orders = orders;
    }

    Route of(CourierRow courier) {
        return of(List.of(courier)).get(courier.id());
    }

    /** The routes of some couriers. Call it in a transaction that sees one state of the database. */
    Map<String, Route> of(List<CourierRow> couriers) {
        if (couriers.isEmpty()) {
            return Map.of();
        }
        List<String> ids = couriers.stream().map(CourierRow::id).toList();
        Map<Long, Order> byId = orders.onRoutes(ids).stream()
                .map(OrderRow::order)
                .collect(Collectors.toMap(Order::id, Function.identity()));
        Map<String, List<Stop>> stops = new HashMap<>();
        jdbc.sql(
                        "select courier_id, order_id, kind from route_stop where courier_id in (:ids) order by courier_id, seq")
                .param("ids", ids)
                .query((rs, _) -> new StopRow(
                        rs.getString("courier_id"), rs.getLong("order_id"), Stop.Kind.valueOf(rs.getString("kind"))))
                .list()
                .forEach(row -> stops.computeIfAbsent(row.courierId(), _ -> new ArrayList<>())
                        .add(new Stop(row.kind(), byId.get(row.orderId()))));
        return couriers.stream()
                .collect(Collectors.toMap(
                        CourierRow::id,
                        courier -> new Route(courier.capacity(), stops.getOrDefault(courier.id(), List.of()))));
    }

    /** The row of the courier has to be locked. */
    void replace(String courier, Route route) {
        jdbc.sql("delete from route_stop where courier_id = :courier")
                .param("courier", courier)
                .update();
        List<Integer> loads = route.loads();
        for (int i = 0; i < route.stops().size(); i++) {
            Stop stop = route.stops().get(i);
            jdbc.sql("""
                            insert into route_stop (courier_id, seq, order_id, kind, load_after, capacity)
                            values (:courier, :seq, :order, :kind, :load, :capacity)
                            """)
                    .param("courier", courier)
                    .param("seq", i + 1)
                    .param("order", stop.order().id())
                    .param("kind", stop.kind().name())
                    .param("load", loads.get(i))
                    .param("capacity", route.capacity())
                    .update();
        }
    }

    /**
     * Gives an order to a courier.
     *
     * @param offer the question that the courier has to answer first, or null if nobody asks
     * @param candidates who was compared, as JSON, or null if a person decided
     */
    void assign(
            long order,
            String courier,
            String madeBy,
            @Nullable Long offer,
            boolean pinned,
            @Nullable String candidates) {
        jdbc.sql("""
                        insert into assignment (order_id, courier_id, made_by, offer_id, pinned, candidates)
                        values (:order, :courier, :madeBy, :offer, :pinned, :candidates::jsonb)
                        """)
                .param("order", order)
                .param("courier", courier)
                .param("madeBy", madeBy)
                .param("offer", offer, Types.BIGINT)
                .param("pinned", pinned)
                .param("candidates", candidates, Types.VARCHAR)
                .update();
    }

    /** The orders of some couriers that are not on board yet. */
    List<Holding> waiting() {
        return jdbc.sql("""
                        select a.order_id, a.courier_id, a.pinned
                        from assignment a join delivery_order o on o.id = a.order_id
                        where a.ended_at is null and o.state in ('OFFERED', 'ASSIGNED')
                        order by a.order_id
                        """)
                .query((rs, _) ->
                        new Holding(rs.getLong("order_id"), rs.getString("courier_id"), rs.getBoolean("pinned")))
                .list();
    }

    /** Who has lost which of these orders after a moment, and should not be asked again so soon. */
    Map<Long, Set<String>> refusals(List<Long> orders, Instant after) {
        Map<Long, Set<String>> refusals = new HashMap<>();
        if (!orders.isEmpty()) {
            jdbc.sql("""
                            select order_id, courier_id from assignment
                            where order_id in (:orders) and ended_at > :after and ending in
                                ('REJECTED', 'EXPIRED', 'GIVEN_BACK', 'COURIER_LOST', 'FELL_BEHIND', 'UNASSIGNED')
                            """)
                    .param("orders", orders)
                    .param("after", after.atOffset(ZoneOffset.UTC))
                    .query(rs -> {
                        refusals.computeIfAbsent(rs.getLong("order_id"), _ -> new HashSet<>())
                                .add(rs.getString("courier_id"));
                    });
        }
        return refusals;
    }

    void pin(long order, boolean pinned) {
        jdbc.sql("update assignment set pinned = :pinned where order_id = :order and ended_at is null")
                .param("order", order)
                .param("pinned", pinned)
                .update();
    }

    Optional<String> courierOf(long order) {
        return jdbc.sql("select courier_id from assignment where order_id = :order and ended_at is null")
                .param("order", order)
                .query(String.class)
                .optional();
    }

    void end(long order, Ending ending, @Nullable String note) {
        jdbc.sql("""
                        update assignment set ended_at = clock_timestamp(), ending = :ending, note = :note
                        where order_id = :order and ended_at is null
                        """)
                .param("order", order)
                .param("ending", ending.name())
                .param("note", note, Types.VARCHAR)
                .update();
    }
}
