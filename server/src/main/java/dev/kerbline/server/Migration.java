package dev.kerbline.server;

import dev.kerbline.server.access.NewKey;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * What only the owner of the schema may do. Runs as a process of its own, so that the service never holds the password
 * of that role.
 */
final class Migration {

    private Migration() {}

    /**
     * Brings the schema up to date, and creates the first key if there is none.
     *
     * @return the first key if it was made up here and nobody knows it yet
     */
    static Optional<String> run(Map<String, String> environment) {
        DataSource owner = new DriverManagerDataSource(
                environment.getOrDefault("KERBLINE_DB_URL", ""),
                environment.getOrDefault("KERBLINE_DB_OWNER", ""),
                environment.getOrDefault("KERBLINE_DB_OWNER_PASSWORD", ""));
        Flyway.configure()
                .dataSource(owner)
                .placeholders(Map.of("app_role", "kerbline_app"))
                .load()
                .migrate();

        String given = environment.getOrDefault("KERBLINE_ADMIN_KEY", "");
        NewKey key = given.isBlank() ? NewKey.random() : NewKey.of(given);
        int created = JdbcClient.create(owner)
                .sql("""
                        insert into api_key (id, name, role, hash)
                        select :id, 'first key', 'ADMIN', :hash where not exists (select from api_key)
                        """)
                .param("id", key.id())
                .param("hash", key.hash())
                .update();
        return created == 1 && given.isBlank() ? Optional.of(key.secret()) : Optional.empty();
    }
}
