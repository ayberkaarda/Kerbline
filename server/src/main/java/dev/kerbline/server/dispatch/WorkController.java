package dev.kerbline.server.dispatch;

import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.orders.OrderView;
import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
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

    private static final int ATTEMPTS = 5;

    private final DispatchService dispatch;
    private final OrderStore orders;

    WorkController(DispatchService dispatch, OrderStore orders) {
        this.dispatch = dispatch;
        this.orders = orders;
    }

    @PostMapping("/picked-up")
    OrderView pickedUp(@PathVariable long id, @Valid @RequestBody CourierRequest request) {
        dispatch.pickedUp(id, request.courierId());
        return order(id);
    }

    @PostMapping("/delivered")
    OrderView delivered(@PathVariable long id, @Valid @RequestBody CourierRequest request) {
        dispatch.delivered(id, request.courierId());
        return order(id);
    }

    @PostMapping("/cancel")
    OrderView cancel(@PathVariable long id) {
        for (int i = 0; i < ATTEMPTS; i++) {
            if (dispatch.cancel(id)) {
                return order(id);
            }
        }
        throw new ApiException(HttpStatus.CONFLICT, "changed", "The order is changing in this moment. Try again.");
    }

    private OrderView order(long id) {
        return orders.find(id).map(OrderView::of).orElseThrow(() -> ApiException.notFound("order", id));
    }
}
