package dev.kerbline.server.orders;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Point;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrderStore {

    private static final String SELECT = """
            select o.*, a.courier_id, coalesce(a.pinned, false) as pinned,
                p.courier_id as previous_courier, p.ending as previous_ending, p.ended_at as previous_ended_at
            from delivery_order o
            left join lateral (
                select courier_id, pinned from assignment
                where order_id = o.id and (ended_at is null or ending = 'DELIVERED')
                order by id desc limit 1) a on true
            left join lateral (
                select courier_id, ending, ended_at from assignment
                where order_id = o.id and ending <> 'DELIVERED'
                order by id desc limit 1) p on true
            """;

    static final RowMapper<OrderRow> ROW = (rs, _) -> new OrderRow(
            order(rs),
            rs.getString("reference"),
            OrderState.valueOf(rs.getString("state")),
            rs.getString("pickup_name"),
            rs.getString("dropoff_name"),
            instant(rs, "placed_at"),
            instant(rs, "picked_up_at"),
            instant(rs, "delivered_at"),
            instant(rs, "cancelled_at"),
            rs.getString("courier_id"),
            rs.getBoolean("pinned"),
            previous(rs));

    private final JdbcClient jdbc;

    OrderStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The order in a row that has all columns of {@code delivery_order}, whose ID may have another name. */
    private static Order order(ResultSet rs) throws SQLException {
        return new Order(
                rs.getLong("id"),
                new Point(rs.getDouble("pickup_latitude"), rs.getDouble("pickup_longitude")),
                new Point(rs.getDouble("dropoff_latitude"), rs.getDouble("dropoff_longitude")),
                rs.getInt("size"),
                instant(rs, "ready_at"),
                instant(rs, "due_from"),
                instant(rs, "due_until"));
    }

    private static OrderRow.@Nullable Previous previous(ResultSet rs) throws SQLException {
        String courier = rs.getString("previous_courier");
        return courier == null
                ? null
                : new OrderRow.Previous(courier, rs.getString("previous_ending"), instant(rs, "previous_ended_at"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** Stores an order, unless there is one with the same reference. Returns the ID if it is new. */
    Optional<Long> add(PlaceOrderRequest request) {
        return jdbc.sql("""
                        insert into delivery_order (reference, pickup_name, pickup_latitude, pickup_longitude,
                            dropoff_name, dropoff_latitude, dropoff_longitude, size, ready_at, due_from, due_until)
                        values (:reference, :pickupName, :pickupLatitude, :pickupLongitude,
                            :dropoffName, :dropoffLatitude, :dropoffLongitude, :size, :readyAt, :dueFrom, :dueUntil)
                        on conflict (reference) do nothing
                        returning id
                        """)
                .param("reference", request.reference())
                .param("pickupName", request.pickup().name())
                .param("pickupLatitude", request.pickup().latitude())
                .param("pickupLongitude", request.pickup().longitude())
                .param("dropoffName", request.dropoff().name())
                .param("dropoffLatitude", request.dropoff().latitude())
                .param("dropoffLongitude", request.dropoff().longitude())
                .param("size", request.size())
                .param("readyAt", time(request.readyAt()))
                .param("dueFrom", time(request.dueFrom()))
                .param("dueUntil", time(request.dueUntil()))
                .query(Long.class)
                .optional();
    }

    public Optional<OrderRow> find(long id) {
        return jdbc.sql(SELECT + "where o.id = :id").param("id", id).query(ROW).optional();
    }

    Optional<OrderRow> find(String reference) {
        return jdbc.sql(SELECT + "where o.reference = :reference")
                .param("reference", reference)
                .query(ROW)
                .optional();
    }

    /** Orders with smaller numbers than {@code before}, the newest first. */
    List<OrderRow> list(@Nullable OrderState state, long before, int limit) {
        return jdbc.sql(SELECT + """
                        where o.id < :before and (:state::text is null or o.state = :state)
                        order by o.id desc limit :limit
                        """)
                .param("before", before)
                .param("state", state == null ? null : state.name())
                .param("limit", limit)
                .query(ROW)
                .list();
    }

    /**
     * Orders of some zones without a courier that will be ready soon, the most urgent first. If there are more than the
     * limit, a quarter of the places goes to any of the others. Otherwise orders that nobody can bring would keep
     * everything out that comes after them.
     */
    public List<OrderRow> open(Collection<String> zones, Instant readyBefore, int limit) {
        return zones.isEmpty()
                ? List.of()
                : jdbc.sql(SELECT + """
                        where o.id in (
                            select id from (
                                select id, row_number() over (order by due_until, id) as place from delivery_order
                                where state = 'PLACED' and zone in (:zones) and ready_at <= :readyBefore) waiting
                            order by place > :urgent, random() limit :limit)
                        order by o.due_until, o.id
                        """)
                        .param("zones", zones)
                        .param("readyBefore", time(readyBefore))
                        .param("urgent", limit - limit / 4)
                        .param("limit", limit)
                        .query(ROW)
                        .list();
    }

    /** Orders that are not over yet, the most urgent first. */
    public List<OrderRow> active() {
        return jdbc.sql(SELECT + """
                        where o.state in ('PLACED', 'OFFERED', 'ASSIGNED', 'PICKED_UP')
                        order by o.due_until, o.id
                        """).query(ROW).list();
    }

    public List<OrderRow> find(Collection<Long> ids) {
        return ids.isEmpty()
                ? List.of()
                : jdbc.sql(SELECT + "where o.id in (:ids) order by o.id")
                        .param("ids", ids)
                        .query(ROW)
                        .list();
    }

    /** The orders on the routes of some couriers. */
    public List<OrderRow> onRoutes(List<String> couriers) {
        return couriers.isEmpty()
                ? List.of()
                : jdbc.sql(SELECT + """
                                where o.id in (
                                    select order_id from assignment where ended_at is null and courier_id in (:couriers))
                                """).param("couriers", couriers).query(ROW).list();
    }

    /** Reads an order that nobody else can change until the transaction ends. */
    public Optional<OrderState> lock(long id) {
        return jdbc.sql("select state from delivery_order where id = :id for update")
                .param("id", id)
                .query((rs, _) -> OrderState.valueOf(rs.getString("state")))
                .optional();
    }

    /** Moves an order on, if it is still in the state that the caller has seen. */
    public boolean change(long id, OrderState from, OrderState to) {
        if (!from.canBecome(to)) {
            throw new IllegalArgumentException("%s cannot become %s".formatted(from, to));
        }
        String at = switch (to) {
            case PICKED_UP -> ", picked_up_at = clock_timestamp()";
            case DELIVERED -> ", delivered_at = clock_timestamp()";
            case CANCELLED -> ", cancelled_at = clock_timestamp()";
            case PLACED, OFFERED, ASSIGNED -> "";
        };
        return jdbc.sql("update delivery_order set state = :to" + at + " where id = :id and state = :from")
                        .param("id", id)
                        .param("from", from.name())
                        .param("to", to.name())
                        .update()
                == 1;
    }
}
