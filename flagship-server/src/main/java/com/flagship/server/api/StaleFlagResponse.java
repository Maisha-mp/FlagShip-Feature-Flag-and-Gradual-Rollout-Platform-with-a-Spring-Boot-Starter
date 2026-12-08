package com.flagship.server.api;

import java.time.Instant;
import java.util.List;

/** One stale flag. reasons: NOT_EVALUATED and/or FULLY_ROLLED_OUT. owner is null for flags that have none. */
public record StaleFlagResponse(
        String key,
        String name,
        String owner,
        List<String> reasons,
        Instant createdAt,
        Instant lastEvaluatedAt,
        Instant fullyRolledOutSince) { }