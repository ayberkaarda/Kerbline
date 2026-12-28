package dev.kerbline.server.dispatch;

import dev.kerbline.server.access.Caller;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.orders.OrderView;
import dev.kerbline.server.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What happens to an order on its way. */
@RestController
@RequestMapping("/v1/orders/{id}")
class WorkController {

    /** Who says so. */
    record CourierRequest(@NotBlank String courierId) {}

    /**
     * An order that a courier has accepted and does not want any more.
     *
     * @param note what the courier says about it
     */
    record GiveBackRequest(
            @NotBlank String courierId,
            @Nullable @Size(min = 1, max = 500) String note) {}

    /**
     * Why an order is not wanted any more.
     *
     * @param reason stays in the history of the order
     */
    record CancelRequest(@Nullable @Size(max = 500) String reason) {}

    private static final int ATTEMPTS = 5;

    private final DispatchService dispatch;
    private final OrderStore orders;
    private final Releases releases;
    private final MeterRegistry metrics;

    WorkController(DispatchService dispatch, OrderStore orders, Releases releases, MeterRegistry metrics) {
        this.dispatch = dispatch;
        this.orders = orders;
        this.releases = releases;
        this.metrics = metrics;
        // A rate needs to see the counter before it grows.
        deliveries(true);
        deliveries(false);
    }

    private Counter deliveries(boolean isKept) {
        return metrics.counter("kerbline.deliveries", "promise", isKept ? "kept" : "broken");
    }

    @PostMapping("/picked-up")
    OrderView pickedUp(@PathVariable long id, @Valid @RequestBody CourierRequest request) {
        dispatch.pickedUp(id, request.courierId());
        return order(id);
    }

    @PostMapping("/delivered")
    OrderView delivered(@PathVariable long id, @Valid @RequestBody CourierRequest request) {
        boolean isFirst = dispatch.delivered(id, request.courierId());
        OrderView order = order(id);
        if (isFirst) {
            deliveries(!Objects.requireNonNull(order.deliveredAt()).isAfter(order.dueUntil()))
                    .increment();
        }
        return order;
    }

    /** The courier cannot do it after all. Somebody else gets it. */
    @PostMapping("/give-back")
    OrderView giveBack(@PathVariable long id, @Valid @RequestBody GiveBackRequest request) {
        dispatch.giveBack(id, request.courierId(), request.note());
        releases.count(Ending.GIVEN_BACK, 1);
        return order(id);
    }

    /** The body is optional. */
    @PostMapping("/cancel")
    OrderView cancel(
            @PathVariable long id,
            @Valid @RequestBody(required = false) @Nullable CancelRequest request,
            @AuthenticationPrincipal Caller caller) {
        String said = request == null || request.reason() == null
                ? ""
                : request.reason().strip();
        String reason = said.isEmpty() ? null : said;
        for (int i = 0; i < ATTEMPTS; i++) {
            if (dispatch.cancel(id, reason, caller.name())) {
                return order(id);
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "changed", "The order is changing in this moment. Try again.");
    }

    private OrderView order(long id) {
        return orders.find(id).map(OrderView::of).orElseThrow(() -> ApiException.notFound("order", id));
    }
}
