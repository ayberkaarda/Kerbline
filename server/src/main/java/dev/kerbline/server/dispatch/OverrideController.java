package dev.kerbline.server.dispatch;

import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.Candidate;
import dev.kerbline.server.access.Caller;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.dispatch.SnapshotReader.Choice;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.orders.OrderView;
import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a dispatcher does by hand. The reason is stored with the order. */
@RestController
@RequestMapping("/v1/orders/{id}")
class OverrideController {

    private static final int ATTEMPTS = 5;

    /**
     * An order for a courier, who is not asked.
     *
     * @param version of the courier, from the candidates. Without it, whatever has changed since then does not matter
     * @param pin whether only a dispatcher may take it away again
     */
    record AssignRequest(
            @NotBlank String courierId,
            @Nullable Long version,
            boolean pin,
            @NotBlank @Size(max = 500) String reason) {}

    /**
     * Something about the courier who has the order.
     *
     * @param courierId who that is, as far as the dispatcher knows. Without it, it does not matter who has it by now
     */
    record ReasonRequest(
            @Nullable String courierId,
            @NotBlank @Size(max = 500) String reason) {}

    /** Everybody on duty, the best one first. */
    record CandidatesView(long orderId, List<CandidateView> items) {}

    private final DispatchService dispatch;
    private final SnapshotReader snapshots;
    private final OrderStore orders;
    private final TravelTimes travel;
    private final Releases releases;

    OverrideController(
            DispatchService dispatch,
            SnapshotReader snapshots,
            OrderStore orders,
            TravelTimes travel,
            Releases releases) {
        this.dispatch = dispatch;
        this.snapshots = snapshots;
        this.orders = orders;
        this.travel = travel;
        this.releases = releases;
    }

    /** What it would mean now if somebody else took the order, or the one who has it. */
    @GetMapping("/candidates")
    CandidatesView candidates(@PathVariable long id) {
        Choice choice = snapshots.choice(id);
        return new CandidatesView(
                id,
                Stream.concat(
                                Candidate.forFirst(choice.snapshot(), travel).stream()
                                        .map(CandidateView::of),
                                choice.lost().stream().map(CandidateView::lost))
                        .toList());
    }

    /** At the best place in the route, even if that breaks a promise. */
    @PostMapping("/assign")
    OrderView assign(
            @PathVariable long id, @Valid @RequestBody AssignRequest request, @AuthenticationPrincipal Caller caller) {
        return retry(
                id,
                () -> dispatch.assign(
                        id,
                        request.courierId(),
                        request.version(),
                        request.pin(),
                        request.reason().strip(),
                        caller.name()));
    }

    /** The next round looks for somebody else. */
    @PostMapping("/unassign")
    OrderView unassign(
            @PathVariable long id, @Valid @RequestBody ReasonRequest request, @AuthenticationPrincipal Caller caller) {
        OrderView order = retry(
                id,
                () -> dispatch.unassign(
                        id, request.courierId(), request.reason().strip(), caller.name()));
        releases.count(Ending.UNASSIGNED, 1);
        return order;
    }

    /** From now on only a dispatcher takes it away from its courier. */
    @PostMapping("/pin")
    OrderView pin(
            @PathVariable long id, @Valid @RequestBody ReasonRequest request, @AuthenticationPrincipal Caller caller) {
        return retry(
                id,
                () -> dispatch.pin(
                        id, request.courierId(), true, request.reason().strip(), caller.name()));
    }

    @PostMapping("/unpin")
    OrderView unpin(
            @PathVariable long id, @Valid @RequestBody ReasonRequest request, @AuthenticationPrincipal Caller caller) {
        return retry(
                id,
                () -> dispatch.pin(
                        id, request.courierId(), false, request.reason().strip(), caller.name()));
    }

    private OrderView retry(long id, BooleanSupplier change) {
        for (int i = 0; i < ATTEMPTS; i++) {
            if (change.getAsBoolean()) {
                return orders.find(id).map(OrderView::of).orElseThrow();
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "changed", "The order is changing in this moment. Try again.");
    }
}
