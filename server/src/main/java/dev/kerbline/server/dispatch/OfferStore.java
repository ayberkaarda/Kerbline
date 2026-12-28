package dev.kerbline.server.dispatch;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Questions to couriers whether they take new orders. */
@Repository
class OfferStore {

    /** What came of a question. */
    enum Answer {
        ACCEPTED,
        REJECTED,
        EXPIRED,
        /** All its orders were cancelled or given to somebody else before the courier answered. */
        WITHDRAWN
    }

    /**
     * An offer as it is stored.
     *
     * @param isOver whether there was no answer in time. The clock of the database says so, for all instances
     * @param orders the ones that it is still about. None if it is closed
     */
    record OfferRow(
            long id,
            String courierId,
            Instant expiresAt,
            boolean isOver,
            @Nullable Answer answer,
            List<Long> orders) {}

    private static final String SELECT = """
            select f.id, f.courier_id, f.expires_at, f.answer,
                f.closed_at is null and f.expires_at <= clock_timestamp() as is_over,
                array(select order_id from assignment where offer_id = f.id and f.closed_at is null and ended_at is null
                    order by order_id) as orders
            from offer f
            """;

    private final JdbcClient jdbc;

    OfferStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OfferRow row(ResultSet rs, int number) throws SQLException {
        String answer = rs.getString("answer");
        return new OfferRow(
                rs.getLong("id"),
                rs.getString("courier_id"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("is_over"),
                answer == null ? null : Answer.valueOf(answer),
                List.of((Long[]) rs.getArray("orders").getArray()));
    }

    long add(String courier, Duration timeout) {
        return jdbc.sql("""
                        insert into offer (courier_id, expires_at)
                        values (:courier, clock_timestamp() + :timeout * interval '1 ms') returning id
                        """)
                .param("courier", courier)
                .param("timeout", timeout.toMillis())
                .query(Long.class)
                .single();
    }

    Optional<OfferRow> find(long id) {
        return jdbc.sql(SELECT + "where f.id = :id")
                .param("id", id)
                .query(OfferStore::row)
                .optional();
    }

    /** The open ones, by courier. */
    Map<String, OfferRow> open() {
        return jdbc.sql(SELECT + "where f.closed_at is null").query(OfferStore::row).list().stream()
                .collect(Collectors.toMap(OfferRow::courierId, Function.identity()));
    }

    Optional<OfferRow> openOf(String courier) {
        return jdbc.sql(SELECT + "where f.closed_at is null and f.courier_id = :courier")
                .param("courier", courier)
                .query(OfferStore::row)
                .optional();
    }

    List<OfferRow> expired() {
        return jdbc.sql(SELECT
                        + "where f.closed_at is null and f.expires_at <= clock_timestamp() order by f.expires_at")
                .query(OfferStore::row)
                .list();
    }

    void close(long id, Answer answer) {
        jdbc.sql(
                        "update offer set closed_at = clock_timestamp(), answer = :answer where id = :id and closed_at is null")
                .param("id", id)
                .param("answer", answer.name())
                .update();
    }

    /** Takes a question back that is about nothing any more. The row of the courier has to be locked. */
    void closeIfEmpty(String courier) {
        openOf(courier)
                .filter(offer -> offer.orders().isEmpty())
                .ifPresent(offer -> close(offer.id(), Answer.WITHDRAWN));
    }
}
