package dev.kerbline.domain;

import java.time.Instant;

/** Where a courier was at a time, as the phone says. */
public record Reading(Instant at, Point place) {}
