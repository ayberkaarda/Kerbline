package dev.kerbline.server;

import dev.kerbline.server.dispatch.TestRounds;
import dev.kerbline.server.zones.TestLeases;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Runs against the real application, connected to PostgreSQL as the restricted runtime role. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Tests start each round themselves. The containers would say this too late for a condition.
        properties = "kerbline.planning.enabled=false")
@AutoConfigureMockMvc
@Import({Infrastructure.class, Api.class, City.class, TestRounds.class, TestLeases.class})
public @interface IntegrationTest {}
