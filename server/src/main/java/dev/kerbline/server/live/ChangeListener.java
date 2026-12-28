package dev.kerbline.server.live;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Hears of every change of an order or a courier, whichever instance made it, as soon as it is committed. The database
 * does not repeat what was said while nobody listened, so after every new connection everything counts as changed.
 */
@Component
class ChangeListener implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeListener.class);
    private static final int WAIT_MILLIS = 5_000;
    private static final int PAUSE_MILLIS = 1_000;

    private final DataSource database;
    private final LiveFeed feed;
    private volatile boolean isRunning;
    private Thread thread = new Thread();

    ChangeListener(DataSource database, LiveFeed feed) {
        this.database = database;
        this.feed = feed;
    }

    @Override
    public void start() {
        isRunning = true;
        thread = Thread.ofPlatform().name("changes").daemon().start(this::run);
    }

    @Override
    public void stop() {
        isRunning = false;
        thread.interrupt();
    }

    @Override
    public boolean isRunning() {
        return isRunning;
    }

    private void run() {
        while (isRunning) {
            try (Connection connection = database.getConnection()) {
                listen(connection);
            } catch (SQLException e) {
                if (isRunning) {
                    LOG.warn("Nobody hears of changes until the database is back: {}", e.getMessage());
                    try {
                        Thread.sleep(PAUSE_MILLIS);
                    } catch (InterruptedException _) {
                        return;
                    }
                }
            }
        }
    }

    private void listen(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("listen kerbline");
            feed.everythingChanged();
            PGConnection postgres = connection.unwrap(PGConnection.class);
            while (isRunning) {
                PGNotification[] news = postgres.getNotifications(WAIT_MILLIS);
                if (news == null || news.length == 0) {
                    // A connection that broke silently would be quiet forever.
                    statement.execute("select 1");
                    continue;
                }
                for (PGNotification each : news) {
                    int colon = each.getParameter().indexOf(':');
                    String id = each.getParameter().substring(colon + 1);
                    Consumer<String> change =
                            each.getParameter().startsWith("order") ? feed::orderChanged : feed::courierChanged;
                    change.accept(id);
                }
            }
            statement.execute("unlisten *");
        }
    }
}
