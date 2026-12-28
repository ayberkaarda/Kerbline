package dev.kerbline.server.orders;

import dev.kerbline.domain.Point;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;

/** An order as the shop sends it. */
record PlaceOrderRequest(
        @NotBlank @Size(max = 100) @Pattern(regexp = "\\P{Cntrl}*")
        String reference,

        @NotNull @Valid Place pickup,
        @NotNull @Valid Place dropoff,
        @NotNull @Min(1) @Max(100) Integer size,
        @NotNull Instant readyAt,
        @NotNull Instant dueFrom,
        @NotNull Instant dueUntil) {

    /** Longer in advance nobody plans, and a wrong year is noticed. */
    static final Duration IN_ADVANCE = Duration.ofDays(30);

    record Place(
            @NotBlank @Size(max = 200) @Pattern(regexp = "\\P{Cntrl}*")
            String name,

            @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {}

    @AssertTrue(message = "must be after readyAt and not before dueFrom")
    boolean isDueUntilPossible() {
        return readyAt == null
                || dueFrom == null
                || dueUntil == null
                || (dueUntil.isAfter(readyAt) && !dueUntil.isBefore(dueFrom));
    }

    boolean isNear(Instant now) {
        return dueUntil.isAfter(now)
                && dueUntil.isBefore(now.plus(IN_ADVANCE))
                && readyAt.isAfter(now.minus(IN_ADVANCE))
                && dueFrom.isAfter(now.minus(IN_ADVANCE));
    }

    /** Whether the stored order is this one. */
    boolean isSameAs(OrderRow row) {
        return row.pickupName().equals(pickup.name())
                && row.dropoffName().equals(dropoff.name())
                && isAt(row.order().pickup(), pickup)
                && isAt(row.order().dropoff(), dropoff)
                && row.order().size() == size
                && isStored(row.order().readyAt(), readyAt)
                && isStored(row.order().dueFrom(), dueFrom)
                && isStored(row.order().dueUntil(), dueUntil);
    }

    private static boolean isAt(Point point, Place place) {
        return point.latitude() == place.latitude() && point.longitude() == place.longitude();
    }

    /** The database rounds to microseconds. */
    private static boolean isStored(Instant stored, Instant sent) {
        return Duration.between(stored, sent).abs().compareTo(Duration.ofNanos(1000)) < 0;
    }
}
