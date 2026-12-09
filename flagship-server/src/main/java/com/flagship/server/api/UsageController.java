package com.flagship.server.api;

import com.flagship.server.service.UsageService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives usage events from applications. It is open to the login check (apps have no login);
 * instead the shared ingest token is checked here. Without a configured token, ingest is off.
 */
@RestController
public class UsageController {

    private final UsageService service;
    private final String ingestToken;

    public UsageController(UsageService service,
                           @Value("${flagship.ingest-token:}") String ingestToken) {
        this.service = service;
        this.ingestToken = ingestToken;
    }

    @PostMapping("/api/projects/{projectKey}/usage")
    public ResponseEntity<Map<String, Object>> ingest(
            @PathVariable String projectKey,
            @RequestHeader(name = "X-Ingest-Token", required = false) String token,
            @RequestBody UsageBatchRequest request) {
        if (!tokenMatches(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "invalid ingest token"));
        }
        int stored = service.ingest(projectKey, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("accepted", stored));
    }

    /** Constant-time comparison: both sides are hashed first, so the length does not leak either. */
    boolean tokenMatches(String given) {
        if (ingestToken == null || ingestToken.isBlank() || given == null) {
            return false;
        }
        return MessageDigest.isEqual(sha256(ingestToken), sha256(given));
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}