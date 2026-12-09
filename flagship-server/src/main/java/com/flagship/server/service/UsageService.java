package com.flagship.server.service;

import com.flagship.core.model.Environment;
import com.flagship.server.api.UsageBatchRequest;
import com.flagship.server.entity.GoalEvent;
import com.flagship.server.entity.UsageExposure;
import com.flagship.server.repository.GoalEventRepository;
import com.flagship.server.repository.UsageExposureRepository;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Validates a batch of usage events and stores it. The whole batch is stored, or none of it. */
@Service
public class UsageService {

    static final int MAX_EVENTS = 1000;
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final UsageExposureRepository exposures;
    private final GoalEventRepository goals;

    public UsageService(UsageExposureRepository exposures, GoalEventRepository goals) {
        this.exposures = exposures;
        this.goals = goals;
    }

    /** @return how many events were stored */
    @Transactional
    public int ingest(String projectKey, UsageBatchRequest request) {
        if (projectKey == null || projectKey.isBlank() || projectKey.length() > 100) {
            throw new IllegalArgumentException("invalid project key");
        }
        if (request == null || request.environment() == null || request.events() == null) {
            throw new IllegalArgumentException("environment and events are required");
        }
        Environment environment;
        try {
            environment = Environment.valueOf(request.environment().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown environment: " + request.environment());
        }
        if (request.events().size() > MAX_EVENTS) {
            throw new IllegalArgumentException("at most " + MAX_EVENTS + " events per batch");
        }

        List<UsageExposure> newExposures = new ArrayList<>();
        List<GoalEvent> newGoals = new ArrayList<>();
        Instant now = Instant.now();
        for (UsageBatchRequest.Event e : request.events()) {
            if (e == null || e.type() == null) {
                throw new IllegalArgumentException("every event needs a type");
            }
            if (e.userHash() == null || !SHA256_HEX.matcher(e.userHash()).matches()) {
                throw new IllegalArgumentException("userHash must be a SHA-256 hash in lower-case hex");
            }
            Instant at = parseTime(e.at(), now);
            switch (e.type()) {
                case "EXPOSURE" -> {
                    requireText(e.flagKey(), "flagKey");
                    requireText(e.variation(), "variation");
                    UsageExposure x = new UsageExposure();
                    x.setProjectKey(projectKey);
                    x.setEnvironment(environment);
                    x.setFlagKey(e.flagKey());
                    x.setVariation(e.variation());
                    x.setUserHash(e.userHash());
                    x.setOccurredAt(at);
                    newExposures.add(x);
                }
                case "GOAL" -> {
                    requireText(e.goal(), "goal");
                    GoalEvent g = new GoalEvent();
                    g.setProjectKey(projectKey);
                    g.setEnvironment(environment);
                    g.setGoal(e.goal());
                    g.setUserHash(e.userHash());
                    g.setOccurredAt(at);
                    newGoals.add(g);
                }
                default -> throw new IllegalArgumentException("unknown event type: " + e.type());
            }
        }
        exposures.saveAll(newExposures);
        goals.saveAll(newGoals);
        return newExposures.size() + newGoals.size();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank() || value.length() > 100) {
            throw new IllegalArgumentException(name + " is required (at most 100 characters)");
        }
    }

    private static Instant parseTime(String text, Instant fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("at must be a UTC time like 2026-12-09T10:00:00Z");
        }
    }
}