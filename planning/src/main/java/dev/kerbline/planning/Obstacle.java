package dev.kerbline.planning;

/** Why a courier cannot take an order. */
public enum Obstacle {
    /** It takes more than the whole vehicle can carry. */
    TOO_BIG,
    /** The order itself would come after the end of its promise. */
    TOO_LATE,
    /** Another order that the courier has would come too late because of it. */
    BREAKS_PROMISE,
    /** The courier would not be done at the end of the shift. */
    SHIFT_ENDS,
    /** The courier has rejected it, given it back or lost it a short time ago. */
    REFUSED,
    /** Nobody knows where the courier is, so there is nothing to compare. */
    SIGNAL_LOST
}
