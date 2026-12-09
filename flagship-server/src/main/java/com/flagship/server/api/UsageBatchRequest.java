package com.flagship.server.api;

import java.util.List;

/** The body an application sends to the ingest endpoint. */
public record UsageBatchRequest(String environment, List<Event> events) {

    public record Event(String type, String flagKey, String variation, String goal,
                        String userHash, String at) { }
}