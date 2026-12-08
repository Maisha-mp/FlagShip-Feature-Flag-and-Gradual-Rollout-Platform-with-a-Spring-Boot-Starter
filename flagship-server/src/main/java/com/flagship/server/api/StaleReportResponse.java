package com.flagship.server.api;

import java.time.Instant;
import java.util.List;

/** The stale flags of a project and the limits that were used to decide. */
public record StaleReportResponse(
        int unusedDays,
        int rolledOutDays,
        Instant generatedAt,
        List<StaleFlagResponse> flags) { }