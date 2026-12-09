package com.flagship.starter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * Posts a batch of usage events to the server's ingest endpoint. The ingest token travels in a header.
 * Any failure is thrown as an exception, which UsageRecorder counts as dropped events.
 */
public final class UsageSender {

    static final String TOKEN_HEADER = "X-Ingest-Token";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient http;
    private final URI endpoint;
    private final String environment;
    private final String ingestToken;
    private final Duration timeout;

    public UsageSender(String serverUrl, String project, String environment, String ingestToken, Duration timeout) {
        if (ingestToken == null || ingestToken.isBlank()) {
            throw new IllegalArgumentException("FlagShip: flagship.ingest-token is required for usage reports");
        }
        this.ingestToken = ingestToken;
        this.environment = environment;
        this.timeout = timeout;
        this.endpoint = URI.create(serverUrl + "/api/projects/" + project + "/usage");
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /** Sends one batch. Throws IllegalStateException if the server is unreachable or refuses the batch. */
    public void send(List<UsageEvent> batch) {
        String json = toJson(batch);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header(TOKEN_HEADER, ingestToken)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("server answered " + response.statusCode() + " for usage events");
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not reach the server for usage events", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while sending usage events", e);
        }
    }

    private String toJson(List<UsageEvent> batch) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("environment", environment);
        ArrayNode events = body.putArray("events");
        for (UsageEvent e : batch) {
            ObjectNode node = events.addObject();
            node.put("type", e.type().name());
            node.put("flagKey", e.flagKey());
            node.put("variation", e.variation());
            node.put("goal", e.goal());
            node.put("userHash", e.userHash());
            node.put("at", e.at().toString());
        }
        try {
            return MAPPER.writeValueAsString(body);
        } catch (IOException e) {
            throw new IllegalStateException("could not write usage events as JSON", e);
        }
    }
}