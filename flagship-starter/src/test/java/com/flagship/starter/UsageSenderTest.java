package com.flagship.starter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UsageSenderTest {

    private HttpServer server;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> token = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private volatile int status = 202;

    @BeforeEach
    void startFakeServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            token.set(exchange.getRequestHeaders().getFirst(UsageSender.TOKEN_HEADER));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopFakeServer() {
        server.stop(0);
    }

    private String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Test
    void postsEventsToTheProjectUsageEndpointWithTheToken() {
        UsageSender sender = new UsageSender(url(), "checkout-app", "PRODUCTION",
                "secret-token", Duration.ofSeconds(2));
        sender.send(List.of(UsageEvent.exposure("new-checkout", "on", "abc123",
                Instant.parse("2026-12-09T10:00:00Z"))));

        assertEquals("/api/projects/checkout-app/usage", path.get());
        assertEquals("secret-token", token.get());
        assertTrue(body.get().contains("\"environment\":\"PRODUCTION\""), body.get());
        assertTrue(body.get().contains("\"flagKey\":\"new-checkout\""), body.get());
        assertTrue(body.get().contains("\"userHash\":\"abc123\""), body.get());
    }

    @Test
    void failsWhenTheServerRefusesTheBatch() {
        status = 401;
        UsageSender sender = new UsageSender(url(), "checkout-app", "PRODUCTION",
                "wrong-token", Duration.ofSeconds(2));
        assertThrows(IllegalStateException.class,
                () -> sender.send(List.of(UsageEvent.goal("purchase", "abc", Instant.now()))));
    }
}