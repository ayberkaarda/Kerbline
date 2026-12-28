package dev.kerbline.server.zones;

import dev.kerbline.server.zones.Leases.Held;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The leases of other instances. */
@TestComponent
public class TestLeases {

    private final JdbcClient jdbc;
    private final ZoneSettings settings;
    private final TransactionTemplate transaction;

    TestLeases(JdbcClient jdbc, ZoneSettings settings, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.transaction = transaction;
    }

    /** Like the real ones, which have a proxy for their transactions. */
    public Leases another() {
        return new Leases(jdbc, settings, new SimpleMeterRegistry()) {
            @Override
            public Held renew() {
                return transaction.execute(_ -> super.renew());
            }

            @Override
            public void leave() {
                transaction.executeWithoutResult(_ -> super.leave());
            }
        };
    }
}
