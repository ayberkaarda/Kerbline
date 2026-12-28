package dev.kerbline.server.dispatch;

import dev.kerbline.planning.Candidate;
import dev.kerbline.planning.Cost;
import dev.kerbline.planning.Obstacle;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A courier who could have taken an order, or could take it now.
 *
 * @param version goes into an assignment by hand, so that it fails if the courier has changed since then
 * @param chosen whether the plan gave them the order
 * @param cost null if nobody knows
 * @param obstacle why the rules do not allow it, or null. A dispatcher can insist, unless the order does not fit
 * @param obstacleOrderId the accepted order that would come too late because of it
 * @param obstacleMinutes for how long the rule would be broken
 * @param pickupAt when it would be fetched
 * @param deliveryAt when the recipient would get it
 */
record CandidateView(
        String courierId,
        long version,
        boolean chosen,
        @Nullable CostView cost,
        @Nullable Obstacle obstacle,
        @Nullable Long obstacleOrderId,
        double obstacleMinutes,
        @Nullable Instant pickupAt,
        @Nullable Instant deliveryAt) {

    private static final TypeReference<List<CandidateView>> LIST = new TypeReference<>() {};

    /**
     * Minutes that the order costs more than the route without it.
     *
     * @param total all of them, weighted: riding counts once, waiting and delay count half, tight counts twice and late
     *     ten times
     */
    record CostView(double riding, double waiting, double delay, double tight, double late, double total) {

        static CostView of(Cost cost) {
            return new CostView(
                    round(cost.riding()),
                    round(cost.waiting()),
                    round(cost.delay()),
                    round(cost.tight()),
                    round(cost.late()),
                    round(cost.total()));
        }
    }

    static CandidateView of(Candidate candidate) {
        return new CandidateView(
                candidate.courierId(),
                candidate.version(),
                candidate.chosen(),
                candidate.route().isEmpty() ? null : CostView.of(candidate.cost()),
                candidate.obstacle().orElse(null),
                candidate.obstacleOrder().orElse(null),
                round(candidate.minutes()),
                candidate.pickupAt().orElse(null),
                candidate.deliveryAt().orElse(null));
    }

    static CandidateView lost(CourierRow courier) {
        return new CandidateView(
                courier.id(), courier.version(), false, null, Obstacle.SIGNAL_LOST, null, 0, null, null);
    }

    static String json(JsonMapper mapper, List<Candidate> candidates) {
        return mapper.writeValueAsString(
                candidates.stream().map(CandidateView::of).toList());
    }

    static List<CandidateView> read(JsonMapper mapper, @Nullable String json) {
        return json == null ? List.of() : mapper.readValue(json, LIST);
    }

    private static double round(double minutes) {
        return Math.round(minutes * 10) / 10.0;
    }
}
