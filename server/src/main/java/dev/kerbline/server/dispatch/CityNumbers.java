package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import dev.kerbline.server.positions.Whereabouts;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Numbers of the whole city. All instances report the same, so nobody adds them up. */
@Component
class CityNumbers {

    private static final List<OrderState> ACTIVE =
            List.of(OrderState.PLACED, OrderState.OFFERED, OrderState.ASSIGNED, OrderState.PICKED_UP);

    private final JdbcClient jdbc;
    private final CourierStore couriers;
    private final Whereabouts whereabouts;
    private final MeterRegistry metrics;
    private final Clock clock;
    private final Map<String, AtomicLong> numbers = new ConcurrentHashMap<>();

    CityNumbers(JdbcClient jdbc, CourierStore couriers, Whereabouts whereabouts, MeterRegistry metrics, Clock clock) {
        this.jdbc = jdbc;
        this.couriers = couriers;
        this.whereabouts = whereabouts;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "15s")
    void count() {
        Map<String, Long> orders = jdbc.sql("""
                        select state, count(*) as number from delivery_order
                        where state in ('PLACED', 'OFFERED', 'ASSIGNED', 'PICKED_UP') group by state
                        """).query().listOfRows().stream()
                .collect(Collectors.toMap(row -> (String) row.get("state"), row -> (Long) row.get("number")));
        ACTIVE.forEach(state -> set("kerbline.orders", "state", state.name(), orders.getOrDefault(state.name(), 0L)));
        // Those that could have a courier by now.
        long oldest = jdbc.sql("""
                        select coalesce(extract(epoch from clock_timestamp() - min(placed_at)), 0)::bigint
                        from delivery_order where state = 'PLACED' and ready_at <= clock_timestamp() + interval '10 min'
                        """).query(Long.class).single();
        set("kerbline.orders.oldest.waiting", "unit", "seconds", oldest);
        List<CourierRow> onDuty = couriers.onDuty(clock.instant());
        long seen = onDuty.stream()
                .filter(courier -> whereabouts.placeOf(courier.id()).isPresent())
                .count();
        set("kerbline.couriers", "signal", "fresh", seen);
        set("kerbline.couriers", "signal", "lost", onDuty.size() - seen);
    }

    private void set(String name, String tag, String value, long number) {
        numbers.computeIfAbsent(name + value, _ -> metrics.gauge(name, List.of(Tag.of(tag, value)), new AtomicLong()))
                .set(number);
    }
}
