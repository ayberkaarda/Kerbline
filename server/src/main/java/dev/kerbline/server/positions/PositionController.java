package dev.kerbline.server.positions;

import dev.kerbline.server.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Takes readings from the phones. Whether they are believed is decided later, in order. */
@RestController
class PositionController {

    record PositionsRequest(@NotEmpty @Size(max = 500) List<@Valid @NotNull PositionRequest> positions) {}

    record PositionRequest(
            @NotNull @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,39}")
            String courierId,

            @NotNull Instant at,
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {}

    record Received(int received) {}

    private static final int PATIENCE_SECONDS = 9;

    private final KafkaTemplate<String, byte[]> kafka;
    private final JsonMapper json;
    private final Clock clock;

    PositionController(KafkaTemplate<String, byte[]> kafka, JsonMapper json, Clock clock) {
        this.kafka = kafka;
        this.json = json;
        this.clock = clock;
    }

    /** Answers when the readings are safe in Kafka. After an error they can all be sent again. */
    @PostMapping("/v1/positions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Received receive(@Valid @RequestBody PositionsRequest request) {
        try {
            CompletableFuture<?>[] sent =
                    request.positions().stream().map(this::send).toArray(CompletableFuture<?>[]::new);
            CompletableFuture.allOf(sent).get(PATIENCE_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (KafkaException | ExecutionException | TimeoutException e) {
            throw unavailable();
        }
        return new Received(request.positions().size());
    }

    /** One courier is one key, so the readings of a courier stay in order. */
    private CompletableFuture<?> send(PositionRequest position) {
        CourierReading reading =
                new CourierReading(position.courierId(), position.at(), position.latitude(), position.longitude());
        return kafka.send(new ProducerRecord<>(
                PositionConfiguration.TOPIC,
                null,
                clock.millis(),
                reading.courierId(),
                json.writeValueAsBytes(reading)));
    }

    private static ApiException unavailable() {
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE, "unavailable", "Kafka did not answer. Send the positions again.");
    }
}
