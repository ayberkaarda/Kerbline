package dev.kerbline.server.zones;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows how the instances share the city. */
@RestController
class ZoneController {

    /**
     * A zone now.
     *
     * @param instance who plans it. Null if nobody does in this moment
     * @param epoch how often that has changed
     * @param waiting orders without a courier
     * @param active all orders that are not over
     */
    record ZoneView(
            String id,
            double south,
            double west,
            double north,
            double east,
            @Nullable String instance,
            @Nullable Instant heldUntil,
            long epoch,
            int waiting,
            int active) {}

    record ZonesView(List<ZoneView> items) {}

    private final JdbcClient jdbc;

    ZoneController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/v1/zones")
    ZonesView zones() {
        return new ZonesView(jdbc.sql("""
                        select z.id, z.epoch,
                            case when z.held_until > clock_timestamp() then z.holder end as holder,
                            case when z.held_until > clock_timestamp() and z.holder is not null
                                then z.held_until end as held_until,
                            count(o.id) filter (where o.state = 'PLACED') as waiting, count(o.id) as active
                        from zone z left join delivery_order o on o.zone = z.id
                            and o.state in ('PLACED', 'OFFERED', 'ASSIGNED', 'PICKED_UP')
                        group by z.id order by z.id
                        """)
                .query((rs, _) -> {
                    Zone zone = Zone.of(rs.getString("id"));
                    OffsetDateTime until = rs.getObject("held_until", OffsetDateTime.class);
                    return new ZoneView(
                            zone.id(),
                            zone.south(),
                            zone.west(),
                            zone.north(),
                            zone.east(),
                            rs.getString("holder"),
                            until == null ? null : until.toInstant(),
                            rs.getLong("epoch"),
                            rs.getInt("waiting"),
                            rs.getInt("active"));
                })
                .list());
    }
}
