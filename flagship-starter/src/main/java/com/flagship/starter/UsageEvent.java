package com.flagship.starter;

import java.time.Instant;

/** One thing the application did with a flag: it saw a variation, or it reached a goal. */
public record UsageEvent(Type type, String flagKey, String variation, String userHash,
                         String goal, Instant at) {

    public enum Type { EXPOSURE, GOAL }

    public static UsageEvent exposure(String flagKey, String variation, String userHash, Instant at) {
        return new UsageEvent(Type.EXPOSURE, flagKey, variation, userHash, null, at);
    }

    public static UsageEvent goal(String goal, String userHash, Instant at) {
        return new UsageEvent(Type.GOAL, null, null, userHash, goal, at);
    }
}