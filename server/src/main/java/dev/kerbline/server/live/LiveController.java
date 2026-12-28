package dev.kerbline.server.live;

import dev.kerbline.geo.TravelTimes;
import dev.kerbline.server.access.Caller;
import dev.kerbline.server.dispatch.CourierView;
import dev.kerbline.server.dispatch.CourierViews;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.orders.OrderView;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** What is going on now, for the people who run the day. */
@RestController
class LiveController {

    /**
     * All of it.
     *
     * @param at the clock of the server
     * @param mapSource where the streets behind the ways are from. Whoever shows them has to show this too
     * @param orders the ones that are not over, the most urgent first
     * @param couriers the ones on duty, and those with something left to do
     */
    record BoardView(Instant at, String mapSource, List<OrderView> orders, List<CourierView> couriers) {}

    private final OrderStore orders;
    private final CourierViews couriers;
    private final TravelTimes travel;
    private final LiveFeed feed;
    private final Clock clock;

    LiveController(OrderStore orders, CourierViews couriers, TravelTimes travel, LiveFeed feed, Clock clock) {
        this.orders = orders;
        this.couriers = couriers;
        this.travel = travel;
        this.feed = feed;
        this.clock = clock;
    }

    @GetMapping("/v1/board")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardView board() {
        return new BoardView(
                clock.instant(),
                travel.source(),
                orders.active().stream().map(OrderView::of).toList(),
                couriers.working());
    }

    /**
     * What changes, as server-sent events. Load the board after each {@code ready}. The stream ends soon after the key was
     * revoked.
     */
    @ApiResponse(
            responseCode = "200",
            description =
                    "`ready` says that the stream has begun, or that something was missed: load the board. `changes` "
                            + "has {orders, couriers}: all of them that are new or different, in the form of the board.",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    @GetMapping(path = "/v1/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter live(@AuthenticationPrincipal Caller caller) {
        return feed.watchAll(caller.keyId());
    }
}
