package dev.kerbline.server.dispatch;

import dev.kerbline.domain.Vehicle;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

    record CouriersView(List<CourierView> items) {}

    private final CourierStore couriers;
    private final CourierViews views;
    private final DispatchService dispatch;
    private final Releases releases;
    private final Clock clock;

    CourierController(
            CourierStore couriers, CourierViews views, DispatchService dispatch, Releases releases, Clock clock) {
        this.couriers = couriers;
        this.views = views;
        this.dispatch = dispatch;
        this.releases = releases;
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
        return ResponseEntity.status(isNew ? HttpStatus.CREATED : HttpStatus.OK).body(views.of(request.id()));
    }

    @GetMapping
    CouriersView list() {
        return new CouriersView(views.all());
    }

    @GetMapping("/{id}")
    CourierView courier(@PathVariable String id) {
        return views.of(id);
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
        return views.of(id);
    }

    /** What is not on board yet goes to others. */
    @PostMapping("/{id}/end-shift")
    CourierView endShift(@PathVariable String id) {
        releases.count(Ending.SHIFT_ENDED, dispatch.endShift(id).size());
        return views.of(id);
    }

    private CourierRow find(String id) {
        return couriers.find(id).orElseThrow(() -> ApiException.notFound("courier", id));
    }
}
