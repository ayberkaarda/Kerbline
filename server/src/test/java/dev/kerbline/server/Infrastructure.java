package dev.kerbline.server;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Containers shared by all tests of the module. The roles come from the same script that production uses. */
@TestConfiguration(proxyBeanMethods = false)
public class Infrastructure {

    public static final String ADMIN_KEY = "test-admin-key-0123456789-0123456789";

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
                    DockerImageName.parse("postgis/postgis:18-3.7-alpine").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("kerbline")
            .withUsername("postgres")
            .withPassword("superuser")
            .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=200")
            .withEnv("KERBLINE_DB_OWNER_PASSWORD", "owner")
            .withEnv("KERBLINE_DB_APP_PASSWORD", "app")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "scripts", "db", "init-roles.sh"), 0755),
                    "/docker-entrypoint-initdb.d/20-init-roles.sh");

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0");

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
        // Every deployment does it again.
        Migration.run(owner());
        Migration.run(owner());
    }

    static Map<String, String> owner() {
        return Map.of(
                "KERBLINE_DB_URL",
                POSTGRES.getJdbcUrl(),
                "KERBLINE_DB_OWNER",
                "kerbline_owner",
                "KERBLINE_DB_OWNER_PASSWORD",
                "owner",
                "KERBLINE_ADMIN_KEY",
                ADMIN_KEY);
    }

    /** The clock of the service. Tests put it forward instead of waiting. */
    public static final class TestClock extends Clock {

        private volatile Duration ahead = Duration.ZERO;

        public void forward(Duration time) {
            ahead = ahead.plus(time);
        }

        public void reset() {
            ahead = Duration.ZERO;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(ahead);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }

    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }

    /** For what the service itself may not do. */
    public static JdbcClient superuser() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser"));
    }

    /** One session, for tables that only it can see. */
    public static SingleConnectionDataSource superuserConnection() {
        return new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser", true);
    }

    @Bean
    DynamicPropertyRegistrar connections() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "kerbline_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
            registry.add(
                    "spring.data.redis.url",
                    () -> "redis://%s:%d".formatted(REDIS.getHost(), REDIS.getMappedPort(6379)));
            // Tests say themselves when a round begins.
            registry.add("kerbline.live.secret", () -> "test-secret-0123456789-0123456789-0123");
            registry.add("kerbline.positions.reload", () -> "500ms");
            registry.add("kerbline.live.every", () -> "100ms");
            registry.add("kerbline.live.keys", () -> "200ms");
            registry.add("kerbline.positions.partitions", () -> "3");
        };
    }
}
