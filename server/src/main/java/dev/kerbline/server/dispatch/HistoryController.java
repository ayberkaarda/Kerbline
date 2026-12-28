package dev.kerbline.server.dispatch;

import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Why an order went where it did. */
@RestController
class HistoryController {

    /**
     * Somebody who had the order, or was asked.
     *
     * @param madeBy the strategy, or the name of the key of a dispatcher
     * @param offeredUntil when the courier had to answer. Null if nobody asked
     * @param answer null if there is none yet, or nobody asked
     * @param ending null if the courier has it now
     * @param note what the courier said at the end
     * @param candidates the couriers that were compared, as the plan saw them. Empty if a person decided
     */
    record AssignmentView(
            String courierId,
            String madeBy,
            Instant madeAt,
            @Nullable Instant offeredUntil,
            OfferStore.@Nullable Answer answer,
            boolean pinned,
            @Nullable Instant endedAt,
            RouteStore.@Nullable Ending ending,
            @Nullable String note,
            List<CandidateView> candidates) {}

    /**
     * What somebody did by hand.
     *
     * @param courierId null if nobody had the order when it was cancelled
     */
    record InterventionView(
            InterventionStore.Action action,
            @Nullable String courierId,
            String reason,
            String madeBy,
            Instant madeAt) {}

    /** All of it, the newest first. */
    record HistoryView(long orderId, List<AssignmentView> assignments, List<InterventionView> interventions) {}

    private final JdbcClient jdbc;
    private final OrderStore orders;
    private final JsonMapper json;

    HistoryController(JdbcClient jdbc, OrderStore orders, JsonMapper json) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.json = json;
    }

    @GetMapping("/v1/orders/{id}/history")
    HistoryView history(@PathVariable long id) {
        if (orders.find(id).isEmpty()) {
            throw ApiException.notFound("order", id);
        }
        return new HistoryView(
                id,
                jdbc.sql("""
                                select a.*, f.expires_at, f.answer
                                from assignment a left join offer f on f.id = a.offer_id
                                where a.order_id = :id order by a.id desc
                                """).param("id", id).query((rs, _) -> assignment(rs)).list(),
                jdbc.sql("select * from intervention where order_id = :id order by id desc")
                        .param("id", id)
                        .query((rs, _) -> new InterventionView(
                                InterventionStore.Action.valueOf(rs.getString("action")),
                                rs.getString("courier_id"),
                                rs.getString("reason"),
                                rs.getString("made_by"),
                                rs.getObject("made_at", OffsetDateTime.class).toInstant()))
                        .list());
    }

    private AssignmentView assignment(ResultSet rs) throws SQLException {
        String answer = rs.getString("answer");
        String ending = rs.getString("ending");
        return new AssignmentView(
                rs.getString("courier_id"),
                rs.getString("made_by"),
                rs.getObject("made_at", OffsetDateTime.class).toInstant(),
                instant(rs, "expires_at"),
                answer == null ? null : OfferStore.Answer.valueOf(answer),
                rs.getBoolean("pinned"),
                instant(rs, "ended_at"),
                ending == null ? null : RouteStore.Ending.valueOf(ending),
                rs.getString("note"),
                CandidateView.read(json, rs.getString("candidates")));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
