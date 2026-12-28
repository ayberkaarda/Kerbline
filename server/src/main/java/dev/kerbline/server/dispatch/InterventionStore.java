package dev.kerbline.server.dispatch;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** What dispatchers did, and why. */
@Repository
class InterventionStore {

    enum Action {
        ASSIGN,
        UNASSIGN,
        PIN,
        UNPIN
    }

    private final JdbcClient jdbc;

    InterventionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void add(long order, String courier, Action action, String reason, String madeBy) {
        jdbc.sql("""
                        insert into intervention (order_id, courier_id, action, reason, made_by)
                        values (:order, :courier, :action, :reason, :madeBy)
                        """)
                .param("order", order)
                .param("courier", courier)
                .param("action", action.name())
                .param("reason", reason)
                .param("madeBy", madeBy)
                .update();
    }
}
