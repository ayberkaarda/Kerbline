package dev.kerbline.server.dispatch;

import org.springframework.boot.test.context.TestComponent;

/** Planning rounds for tests of other packages. */
@TestComponent
public class TestRounds {

    private final Planner planner;

    TestRounds(Planner planner) {
        this.planner = planner;
    }

    public void plan() {
        planner.run();
    }
}
