package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.server.orders.OrderRow;
import dev.kerbline.server.orders.OrderStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Who has which order, and in which order the stops are made. */
@Repository
class RouteStore {

    /** Why an assignment is over. */
    enum Ending {
        DELIVERED,
        CANCELLED,
        SHIFT_ENDED
    }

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

    void assign(long order, String courier, String madeBy) {
        jdbc.sql("insert into assignment (order_id, courier_id, made_by) values (:order, :courier, :madeBy)")
                .param("order", order)
                .param("courier", courier)
                .param("madeBy", madeBy)
                .update();
    }

    Optional<String> courierOf(long order) {
        return jdbc.sql("select courier_id from assignment where order_id = :order and ended_at is null")
                .param("order", order)
                .query(String.class)
                .optional();
    }

    void end(long order, Ending ending) {
        jdbc.sql(
                        "update assignment set ended_at = now(), ending = :ending where order_id = :order and ended_at is null")
                .param("order", order)
                .param("ending", ending.name())
                .update();
    }
}
