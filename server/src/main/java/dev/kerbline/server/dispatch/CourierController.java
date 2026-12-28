package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Reading;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.planning.Timetable;
import dev.kerbline.planning.TravelTimes;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Couriers, their shifts and what they still have to do. */
@RestController
@RequestMapping("/v1/couriers")
class CourierController {

    private static final Duration LONGEST_SHIFT = Duration.ofHours(24);

    record AddCourierRequest(
            @NotNull @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,39}")
            String id,

            @NotNull Vehicle vehicle,
            @NotNull @Min(1) @Max(100) Integer capacity) {}

    record ShiftRequest(@NotNull Instant endsAt) {}

    /** A courier now. */
    record CourierView(
            String id,
            Vehicle vehicle,
            int capacity,
            int onBoard,
            boolean onDuty,
            @Nullable Instant shiftEndsAt,
            @Nullable PositionView position,
            List<StopView> stops) {}

    /**
     * The last place.
     *
     * @param fresh whether it is new enough to plan with
     */
    record PositionView(double latitude, double longitude, Instant at, boolean fresh) {}

    /**
     * A stop that is still to be made.
     *
     * @param arrivesAt null if nobody knows where the courier is
     */
    record StopView(
            long orderId,
            Stop.Kind kind,
            double latitude,
            double longitude,
            int loadAfter,
            @Nullable Instant arrivesAt) {}

    record CouriersView(List<CourierView> items) {}

    private final CourierStore couriers;
    private final RouteStore routes;
    private final DispatchService dispatch;
    private final Whereabouts whereabouts;
    private final TravelTimes travel;
    private final Clock clock;

    CourierController(
            CourierStore couriers,
            RouteStore routes,
            DispatchService dispatch,
            Whereabouts whereabouts,
            TravelTimes travel,
            Clock clock) {
        this.couriers = couriers;
        this.routes = routes;
        this.dispatch = dispatch;
        this.whereabouts = whereabouts;
        this.travel = travel;
        this.clock = clock;
    }

    /** The same request again changes nothing. */
    @PostMapping
    ResponseEntity<CourierView> add(@Valid @RequestBody AddCourierRequest request) {
        boolean isNew = couriers.add(request.id(), request.vehicle(), request.capacity());
        CourierRow row = find(request.id());
        if (row.vehicle() != request.vehicle() || row.capacity() != request.capacity()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "id_taken",
                    "There is another courier with the ID %s.".formatted(request.id()));
        }
        return ResponseEntity.status(isNew ? HttpStatus.CREATED : HttpStatus.OK).body(view(row, routes.of(row)));
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CouriersView list() {
        List<CourierRow> rows = couriers.list();
        Map<String, Route> current = routes.of(rows);
        return new CouriersView(
                rows.stream().map(row -> view(row, current.get(row.id()))).toList());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CourierView courier(@PathVariable String id) {
        CourierRow row = find(id);
        return view(row, routes.of(row));
    }

    /** Also changes the end of a shift that has begun. */
    @PostMapping("/{id}/start-shift")
    CourierView startShift(@PathVariable String id, @Valid @RequestBody ShiftRequest request) {
        Instant now = clock.instant();
        if (!request.endsAt().isAfter(now) || request.endsAt().isAfter(now.plus(LONGEST_SHIFT))) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "impossible_shift",
                    "A shift ends in the future, within %d hours.".formatted(LONGEST_SHIFT.toHours()));
        }
        dispatch.startShift(id, request.endsAt());
        CourierRow row = find(id);
        return view(row, routes.of(row));
    }

    /** What is not on board yet goes to others. */
    @PostMapping("/{id}/end-shift")
    CourierView endShift(@PathVariable String id) {
        dispatch.endShift(id);
        CourierRow row = find(id);
        return view(row, routes.of(row));
    }

    private CourierRow find(String id) {
        return couriers.find(id).orElseThrow(() -> ApiException.notFound("courier", id));
    }

    private CourierView view(CourierRow row, Route route) {
        Instant now = clock.instant();
        Reading last = whereabouts.lastOf(row.id()).orElse(null);
        Timetable times = last == null ? null : Timetable.of(route, row.vehicle(), last.place(), now, travel);
        List<Integer> loads = route.loads();
        List<StopView> stops = new ArrayList<>();
        for (int i = 0; i < route.stops().size(); i++) {
            Stop stop = route.stops().get(i);
            stops.add(new StopView(
                    stop.order().id(),
                    stop.kind(),
                    stop.place().latitude(),
                    stop.place().longitude(),
                    loads.get(i),
                    times == null ? null : times.entries().get(i).arrivesAt()));
        }
        return new CourierView(
                row.id(),
                row.vehicle(),
                row.capacity(),
                route.onBoard(),
                row.shiftEndsAt() != null && row.shiftEndsAt().isAfter(now),
                row.shiftEndsAt(),
                last == null
                        ? null
                        : new PositionView(
                                last.place().latitude(),
                                last.place().longitude(),
                                last.at(),
                                whereabouts.placeOf(row.id()).isPresent()),
                stops);
    }
}
