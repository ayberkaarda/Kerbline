package dev.kerbline.domain;

import static dev.kerbline.domain.OrderState.ASSIGNED;
import static dev.kerbline.domain.OrderState.CANCELLED;
import static dev.kerbline.domain.OrderState.DELIVERED;
import static dev.kerbline.domain.OrderState.OFFERED;
import static dev.kerbline.domain.OrderState.PICKED_UP;
import static dev.kerbline.domain.OrderState.PLACED;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderStateTest {

    @Test
    void whatIsOnBoardCannotGoBackOrBeCancelled() {
        assertThat(PICKED_UP.canBecome(DELIVERED)).isTrue();
        assertThat(PICKED_UP.canBecome(PLACED)).isFalse();
        assertThat(PICKED_UP.canBecome(CANCELLED)).isFalse();
    }

    @Test
    void anAssignmentCanBeTakenBack() {
        assertThat(PLACED.canBecome(ASSIGNED)).isTrue();
        assertThat(ASSIGNED.canBecome(PLACED)).isTrue();
        assertThat(PLACED.canBecome(PICKED_UP)).isFalse();
    }

    @Test
    void nobodyFetchesWhatIsOnlyOffered() {
        assertThat(OFFERED.canBecome(ASSIGNED)).isTrue();
        assertThat(OFFERED.canBecome(PLACED)).isTrue();
        assertThat(OFFERED.canBecome(PICKED_UP)).isFalse();
        assertThat(ASSIGNED.canBecome(OFFERED)).isFalse();
    }

    @Test
    void theEndIsTheEnd() {
        for (OrderState state : OrderState.values()) {
            assertThat(state.isOver()).isEqualTo(state == DELIVERED || state == CANCELLED);
        }
    }
}
