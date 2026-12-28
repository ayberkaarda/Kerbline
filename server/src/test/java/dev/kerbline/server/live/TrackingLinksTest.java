package dev.kerbline.server.live;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrackingLinksTest {

    private final TrackingLinks links = new TrackingLinks(new LiveSettings(
            Duration.ofSeconds(1),
            Duration.ofSeconds(10),
            1,
            1,
            "a-secret-of-32-characters-or-more",
            Duration.ofHours(2)));

    @ParameterizedTest
    @ValueSource(longs = {1, 4001, 1_000_000_000_000_000_000L, Long.MAX_VALUE})
    void everyNumberHasALink(long order) {
        assertThat(links.order(links.token(order))).hasValue(order);
    }

    @Test
    void aNumberThatIsTooLargeIsNoLink() {
        assertThat(links.order("9999999999999999999.x")).isEmpty();
        assertThat(links.order("99999999999999999999.x")).isEmpty();
    }
}
