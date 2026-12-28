package dev.kerbline.domain;

import java.util.EnumSet;
import java.util.Set;

/** Where an order is on its way from the shop to the recipient. */
public enum OrderState {
    /** Has no courier. The next planning round looks for one. */
    PLACED,
    /** Reserved for a courier who has not answered yet. */
    OFFERED,
    /** A courier will fetch it. */
    ASSIGNED,
    /** On board. From now on nobody but this courier can deliver it. */
    PICKED_UP,
    DELIVERED,
    CANCELLED;

    private Set<OrderState> next() {
        return switch (this) {
            case PLACED -> EnumSet.of(OFFERED, ASSIGNED, CANCELLED);
            case OFFERED -> EnumSet.of(PLACED, ASSIGNED, CANCELLED);
            case ASSIGNED -> EnumSet.of(PLACED, PICKED_UP, CANCELLED);
            case PICKED_UP -> EnumSet.of(DELIVERED);
            case DELIVERED, CANCELLED -> EnumSet.noneOf(OrderState.class);
        };
    }

    public boolean canBecome(OrderState other) {
        return next().contains(other);
    }

    public boolean isOver() {
        return next().isEmpty();
    }
}
