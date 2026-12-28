package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Vehicle;
import java.sql.Types;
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
class CourierStore {

    private static final RowMapper<CourierRow> ROW = (rs, _) -> {
        OffsetDateTime shift = rs.getObject("shift_ends_at", OffsetDateTime.class);
        return new CourierRow(
                rs.getString("id"),
                Vehicle.valueOf(rs.getString("vehicle")),
                rs.getInt("capacity"),
                shift == null ? null : shift.toInstant(),
                rs.getLong("version"));
    };

    private final JdbcClient jdbc;

    CourierStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether it is new. */
    boolean add(String id, Vehicle vehicle, int capacity) {
        return jdbc.sql("""
                        insert into courier (id, vehicle, capacity) values (:id, :vehicle, :capacity)
                        on conflict (id) do nothing
                        """)
                        .param("id", id)
                        .param("vehicle", vehicle.name())
                        .param("capacity", capacity)
                        .update()
                == 1;
    }

    Optional<CourierRow> find(String id) {
        return jdbc.sql("select * from courier where id = :id")
                .param("id", id)
                .query(ROW)
                .optional();
    }

    List<CourierRow> find(Collection<String> ids) {
        return ids.isEmpty()
                ? List.of()
                : jdbc.sql("select * from courier where id in (:ids) order by id")
                        .param("ids", ids)
                        .query(ROW)
                        .list();
    }

    List<CourierRow> list() {
        return jdbc.sql("select * from courier order by id").query(ROW).list();
    }

    List<CourierRow> onDuty(Instant now) {
        return jdbc.sql("select * from courier where shift_ends_at > :now order by id")
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(ROW)
                .list();
    }

    /** Couriers whose shift was over at a moment, and who have orders that nobody has fetched. */
    List<CourierRow> offDuty(Instant since) {
        return jdbc.sql("""
                        select * from courier c where c.shift_ends_at <= :since and exists (
                            select from assignment a join delivery_order o on o.id = a.order_id
                            where a.courier_id = c.id and a.ended_at is null and o.state in ('OFFERED', 'ASSIGNED'))
                        order by c.id
                        """)
                .param("since", since.atOffset(ZoneOffset.UTC))
                .query(ROW)
                .list();
    }

    /** Nobody else changes the route or the shift until the transaction ends. Plans of before are void after it. */
    Optional<CourierRow> change(String id) {
        return jdbc.sql("update courier set version = version + 1 where id = :id returning *")
                .param("id", id)
                .query(ROW)
                .optional();
    }

    /** Like {@link #change(String)}, but only if nothing has changed since then and the courier is on duty. */
    Optional<CourierRow> change(String id, long version, Instant now) {
        return jdbc.sql("""
                        update courier set version = version + 1
                        where id = :id and version = :version and shift_ends_at > :now
                        returning *
                        """)
                .param("id", id)
                .param("version", version)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(ROW)
                .optional();
    }

    void setShift(String id, @Nullable Instant endsAt) {
        jdbc.sql("update courier set shift_ends_at = :endsAt where id = :id")
                .param("id", id)
                .param("endsAt", endsAt == null ? null : endsAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }
}
