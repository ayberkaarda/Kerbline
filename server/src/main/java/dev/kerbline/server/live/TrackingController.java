package dev.kerbline.server.live;

import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.web.ApiException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import java.util.OptionalLong;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** An order as its recipient sees it. They have a link and no key. */
@RestController
class TrackingController {

    /** What the shop puts into the link for the recipient. */
    record TokenView(long orderId, String token) {}

    private final OrderStore orders;
    private final TrackingViews views;
    private final TrackingLinks links;
    private final LiveFeed feed;

    TrackingController(OrderStore orders, TrackingViews views, TrackingLinks links, LiveFeed feed) {
        this.orders = orders;
        this.views = views;
        this.links = links;
        this.feed = feed;
    }

    @GetMapping("/v1/orders/{id}/tracking")
    TokenView token(@PathVariable long id) {
        if (orders.find(id).isEmpty()) {
            throw ApiException.notFound("order", id);
        }
        return new TokenView(id, links.token(id));
    }

    @SecurityRequirements
    @GetMapping("/v1/tracking/{token}")
    TrackingView order(@PathVariable String token) {
        return views.of(orderOf(token)).orElseThrow(TrackingController::over);
    }

    /** The same again whenever it changes, as server-sent events. */
    @ApiResponse(
            responseCode = "200",
            description = "`order` has the order as the request without `/live` gives it, first as it is now.",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    @SecurityRequirements
    @GetMapping(path = "/v1/tracking/{token}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter live(@PathVariable String token) {
        long order = orderOf(token);
        if (views.of(order).isEmpty()) {
            throw over();
        }
        return feed.watch(order);
    }

    private long orderOf(String token) {
        OptionalLong order = links.order(token);
        if (order.isEmpty() || orders.find(order.getAsLong()).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "There is no such order.");
        }
        return order.getAsLong();
    }

    private static ApiException over() {
        return new ApiException(HttpStatus.GONE, "over", "This order is over.");
    }
}
