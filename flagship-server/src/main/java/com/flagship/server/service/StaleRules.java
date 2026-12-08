package com.flagship.server.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * FR9 as plain functions of explicit times, so the limits can be tested without waiting 30 days.
 * A flag is stale when it was not evaluated for a long time, or has been fully rolled out for a while.
 */
public final class StaleRules {

    public static final String NOT_EVALUATED = "NOT_EVALUATED";
    public static final String FULLY_ROLLED_OUT = "FULLY_ROLLED_OUT";

    private StaleRules() { }

    /**
     * The reasons why a flag is stale (empty = not stale).
     *
     * @param createdAt           when the flag was created; counts as the last sign of life when it was never evaluated
     * @param lastEvaluatedAt     when an application last evaluated it, or null if none reported
     * @param fullyRolledOutSince since when PRODUCTION has been fully rolled out, or null if it is not
     */
    public static List<String> reasons(Instant createdAt, Instant lastEvaluatedAt, Instant fullyRolledOutSince,
                                       Instant now, Duration unusedFor, Duration rolledOutFor) {
        List<String> reasons = new ArrayList<>();
        Instant lastSign = lastEvaluatedAt != null ? lastEvaluatedAt : createdAt;
        if (!lastSign.plus(unusedFor).isAfter(now)) {
            reasons.add(NOT_EVALUATED);
        }
        if (fullyRolledOutSince != null && !fullyRolledOutSince.plus(rolledOutFor).isAfter(now)) {
            reasons.add(FULLY_ROLLED_OUT);
        }
        return reasons;
    }

    /**
     * True when this stored environment configuration serves its rollout variation to everybody
     * the earlier steps did not catch: the kill switch is off and the rollout is at 100 percent.
     */
    public static boolean fullyRolledOut(JsonNode config) {
        if (config == null || config.path("killSwitchOn").asBoolean(false)) {
            return false;
        }
        JsonNode rollout = config.path("rollout");
        return rollout.isObject() && rollout.path("percent").asDouble(0) >= 100.0;
    }
}