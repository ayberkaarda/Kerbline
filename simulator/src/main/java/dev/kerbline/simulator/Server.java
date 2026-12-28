package dev.kerbline.simulator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A running server, by its public API. */
final class Server {

    /** An answer, whatever it says. */
    record Answer(int status, JsonNode body) {

        boolean isFine() {
            return status < 300;
        }
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TIMEOUT)
            .build();
    private final JsonMapper json = new JsonMapper();
    private final String api;
    private final String key;

    /** The address and the key come from the environment. */
    Server() {
        this.api = Objects.requireNonNullElse(System.getenv("KERBLINE_API"), "http://localhost:8080");
        this.key =
                Objects.requireNonNullElse(System.getenv("KERBLINE_ADMIN_KEY"), "demo-admin-key-change-me-0123456789");
    }

    Answer get(String path) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder().GET(), path);
    }

    Answer post(String path, Map<String, ?> body) throws IOException, InterruptedException {
        return send(
                HttpRequest.newBuilder()
                        .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
                        .header("Content-Type", "application/json"),
                path);
    }

    private Answer send(HttpRequest.Builder request, String path) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = client.send(
                request.uri(URI.create(api + path))
                        .timeout(TIMEOUT)
                        .header("Authorization", "Bearer " + key)
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        return new Answer(response.statusCode(), json.readTree(response.body()));
    }
}
