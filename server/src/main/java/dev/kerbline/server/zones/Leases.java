package dev.kerbline.server.zones;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which zones this instance plans. All instances share them evenly, without talking to each other: each one looks at
 * which ones there are and takes no more than its part. Only the clock of the database counts.
 */
@Component
public class Leases {

    private static final Logger LOG = LoggerFactory.getLogger(Leases.class);

    /** The zones that an instance had at one moment, and the epoch of each. */
    public record Held(String instance, Map<String, Long> epochs) {

        public Set<String> zones() {
            return epochs.keySet();
        }
    }

    private record Taken(String zone, boolean hadHolder) {}

    private final JdbcClient jdbc;
    private final String me;
    private final Duration lease;
    private final AtomicInteger held;
    private final Counter taken;
    private volatile boolean isLeaving;

    Leases(JdbcClient jdbc, ZoneSettings settings, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.me = settings.instance().isBlank() ? UUID.randomUUID().toString() : settings.instance();
        this.lease = settings.lease();
        this.held = metrics.gauge("kerbline.zones.held", new AtomicInteger());
        this.taken = metrics.counter("kerbline.zones.taken");
    }

    /** Says that this instance is alive, gives back what is too much, and takes what nobody has. */
    @Transactional
    public Held renew() {
        if (isLeaving) {
            return new Held(me, Map.of());
        }
        jdbc.sql("""
                        insert into instance values (:me, clock_timestamp() + :lease * interval '1 ms')
                        on conflict (id) do update set alive_until = excluded.alive_until
                        """).param("me", me).param("lease", lease.toMillis()).update();
        int share = jdbc.sql("""
                        select z.count / i.count + case when i.before < z.count % i.count then 1 else 0 end
                        from (select count(*) from zone) z,
                            (select count(*), count(*) filter (where id < :me) as before
                            from instance where alive_until > clock_timestamp()) i
                        """).param("me", me).query(Integer.class).single();
        jdbc.sql("""
                        update zone set holder = null where id in (
                            select id from zone where holder = :me order by id offset :share for update)
                        """).param("me", me).param("share", share).update();
        int kept =
                jdbc.sql("""
                        update zone set held_until = clock_timestamp() + :lease * interval '1 ms',
                            epoch = epoch + case when held_until <= clock_timestamp() then 1 else 0 end
                        where holder = :me
                        """).param("me", me).param("lease", lease.toMillis()).update();
        List<Taken> news = jdbc.sql("""
                        update zone set holder = :me, epoch = epoch + 1,
                            held_until = clock_timestamp() + :lease * interval '1 ms'
                        where id in (
                            select id from zone where holder is null or held_until <= clock_timestamp()
                            order by id limit :free for update skip locked)
                        returning id, epoch > 1 as had_holder
                        """)
                .param("me", me)
                .param("lease", lease.toMillis())
                .param("free", Math.max(0, share - kept))
                .query((rs, _) -> new Taken(rs.getString("id"), rs.getBoolean("had_holder")))
                .list();
        if (!news.isEmpty()) {
            LOG.info(
                    "This instance plans the zones {} now",
                    news.stream().map(Taken::zone).toList());
            news.stream().filter(Taken::hadHolder).forEach(_ -> taken.increment());
        }
        Held now = new Held(
                me,
                jdbc.sql("select id, epoch from zone where holder = :me").param("me", me).query().listOfRows().stream()
                        .collect(Collectors.toMap(row -> (String) row.get("id"), row -> (Long) row.get("epoch"))));
        held.set(now.epochs().size());
        return now;
    }

    /**
     * Makes sure that nobody takes the zones of some orders until the transaction ends.
     *
     * @param then what this instance had when it began to plan
     * @return the orders whose zones it has had all the time since then. If its time is over, it has been away for so long
     *     that the plan is old, even if nobody else has taken them yet
     */
    public Set<Long> keep(Collection<Long> orders, Held then) {
        Set<Long> kept = new HashSet<>();
        jdbc.sql("""
                        select o.id, z.id as zone, z.epoch from delivery_order o join zone z on z.id = o.zone
                        where o.id in (:orders) and z.holder = :me and z.held_until > clock_timestamp()
                        order by z.id for share of z
                        """).param("orders", orders).param("me", then.instance()).query(rs -> {
            if (then.epochs().getOrDefault(rs.getString("zone"), -1L) == rs.getLong("epoch")) {
                kept.add(rs.getLong("id"));
            }
        });
        return kept;
    }

    /** Whoever leaves in peace does not let the others wait. */
    @EventListener(ContextClosedEvent.class)
    @Transactional
    public void leave() {
        isLeaving = true;
        // In the same order as above, so that the two do not wait for each other.
        jdbc.sql("delete from instance where id = :me or alive_until < clock_timestamp() - interval '1 day'")
                .param("me", me)
                .update();
        jdbc.sql("update zone set holder = null where holder = :me")
                .param("me", me)
                .update();
    }
}
