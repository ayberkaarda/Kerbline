package dev.kerbline.server.dispatch;

import java.sql.Types;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** What dispatchers did, and why. */
@Repository
class InterventionStore {

    enum Action {
        ASSIGN,
        UNASSIGN,
        PIN,
        UNPIN,
        CANCEL
    }

    private final JdbcClient jdbc;

    InterventionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param courier who had the order. Null only if nobody had it when it was cancelled */
    void add(long order, @Nullable String courier, Action action, String reason, String madeBy) {
        jdbc.sql("""
                        insert into intervention (order_id, courier_id, action, reason, made_by)
                        values (:order, :courier, :action, :reason, :madeBy)
                        """)
                .param("order", order)
                .param("courier", courier, Types.VARCHAR)
                .param("action", action.name())
                .param("reason", reason)
                .param("madeBy", madeBy)
                .update();
    }
}
