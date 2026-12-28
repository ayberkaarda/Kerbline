package dev.kerbline.server.orders;

import dev.kerbline.domain.OrderState;
import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Orders of the shop. */
@RestController
@RequestMapping("/v1/orders")
class OrderController {

    /** A page of orders. {@code next} goes into {@code before} for the page after it. */
    record Orders(List<OrderView> items, @Nullable Long next) {}

    private final OrderStore orders;
    private final Clock clock;

    OrderController(OrderStore orders, Clock clock) {
        this.orders = orders;
        this.clock = clock;
    }

    /** The same request again changes nothing and gets the same order. */
    @PostMapping
    ResponseEntity<OrderView> place(@Valid @RequestBody PlaceOrderRequest request) {
        Optional<OrderRow> before = orders.find(request.reference());
        if (before.isEmpty()) {
            if (!request.isNear(clock.instant())) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "not_plannable",
                        "The promise has to end in the future, within %d days."
                                .formatted(PlaceOrderRequest.IN_ADVANCE.toDays()));
            }
            Optional<Long> added = orders.add(request);
            if (added.isPresent()) {
                return ResponseEntity.created(URI.create("/v1/orders/" + added.get()))
                        .body(order(added.get()));
            }
            before = orders.find(request.reference());
        }
        return before.filter(request::isSameAs)
                .map(row -> ResponseEntity.ok(OrderView.of(row)))
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "reference_taken",
                        "There is another order with the reference %s.".formatted(request.reference())));
    }

    @GetMapping
    Orders list(
            @RequestParam(required = false) @Nullable OrderState state,
            @RequestParam(defaultValue = "" + Long.MAX_VALUE) long before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        List<OrderView> items =
                orders.list(state, before, limit).stream().map(OrderView::of).toList();
        return new Orders(items, items.size() < limit ? null : items.getLast().id());
    }

    @GetMapping("/{id}")
    OrderView order(@PathVariable long id) {
        return orders.find(id).map(OrderView::of).orElseThrow(() -> ApiException.notFound("order", id));
    }
}
