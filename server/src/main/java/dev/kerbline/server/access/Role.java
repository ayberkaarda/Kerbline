package dev.kerbline.server.access;

import java.util.EnumSet;
import java.util.Set;

/** What a key may do. */
public enum Role {
    /** Watches. */
    READER,
    /** Places orders and cancels them. The operator has one system for all its shops, so this key is for all orders. */
    SHOP,
    /** The service behind the app of the couriers: sends where they are and what they have done. */
    GATEWAY,
    /** Runs the day. */
    DISPATCHER,
    /** Also changes keys. */
    ADMIN;

    /** A group of requests. */
    enum Right {
        READ,
        ORDER,
        REPORT,
        DISPATCH,
        KEYS
    }

    Set<Right> rights() {
        return switch (this) {
            case READER -> EnumSet.of(Right.READ);
            case SHOP -> EnumSet.of(Right.ORDER);
            case GATEWAY -> EnumSet.of(Right.REPORT);
            case DISPATCHER -> EnumSet.of(Right.READ, Right.ORDER, Right.REPORT, Right.DISPATCH);
            case ADMIN -> EnumSet.allOf(Right.class);
        };
    }
}
