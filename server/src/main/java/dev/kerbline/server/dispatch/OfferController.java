package dev.kerbline.server.dispatch;

import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.web.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Answers of couriers. The open question of a courier is in the courier. */
@RestController
@RequestMapping("/v1/offers/{id}")
class OfferController {

    record AcceptRequest(@NotBlank String courierId) {}

    /**
     * A no.
     *
     * @param note what the courier says about it
     */
    record RejectRequest(
            @NotBlank String courierId,
            @Nullable @Size(min = 1, max = 500) String note) {}

    /**
     * An offer.
     *
     * @param answer null as long as there is none
     * @param orderIds what it is still about. Empty if it is closed
     */
    record OfferView(
            long id, String courierId, Instant expiresAt, OfferStore.@Nullable Answer answer, List<Long> orderIds) {}

    private final DispatchService dispatch;
    private final OfferStore offers;
    private final Releases releases;
    private final MeterRegistry metrics;

    OfferController(DispatchService dispatch, OfferStore offers, Releases releases, MeterRegistry metrics) {
        this.dispatch = dispatch;
        this.offers = offers;
        this.releases = releases;
        this.metrics = metrics;
        // A rate needs to see the counter before it grows.
        for (OfferStore.Answer answer : List.of(OfferStore.Answer.ACCEPTED, OfferStore.Answer.REJECTED)) {
            metrics.counter("kerbline.offers", "answer", answer.name());
        }
    }

    @GetMapping
    OfferView offer(@PathVariable long id) {
        return offers.find(id)
                .map(row -> new OfferView(row.id(), row.courierId(), row.expiresAt(), row.answer(), row.orders()))
                .orElseThrow(() -> ApiException.notFound("offer", id));
    }

    /** All its orders. The same answer again changes nothing. */
    @PostMapping("/accept")
    OfferView accept(@PathVariable long id, @Valid @RequestBody AcceptRequest request) {
        count(dispatch.accept(id, request.courierId()), OfferStore.Answer.ACCEPTED);
        return offer(id);
    }

    /** The courier is not asked for these orders again for a while. */
    @PostMapping("/reject")
    OfferView reject(@PathVariable long id, @Valid @RequestBody RejectRequest request) {
        List<Long> orders = dispatch.reject(id, request.courierId(), request.note());
        count(!orders.isEmpty(), OfferStore.Answer.REJECTED);
        releases.count(Ending.REJECTED, orders.size());
        return offer(id);
    }

    private void count(boolean isFirst, OfferStore.Answer answer) {
        if (isFirst) {
            metrics.counter("kerbline.offers", "answer", answer.name()).increment();
        }
    }
}
