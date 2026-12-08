package com.flagship.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.server.service.StaleRules;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** FR9: the two limits (30 days not evaluated, 14 days fully rolled out), tested with explicit times. */
class StaleRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
    private static final Duration UNUSED = Duration.ofDays(30);
    private static final Duration ROLLED = Duration.ofDays(14);

    private final ObjectMapper mapper = new ObjectMapper();

    private static Instant daysAgo(long days) {
        return NOW.minus(Duration.ofDays(days));
    }

    private static List<String> reasons(Instant created, Instant evaluated, Instant rolledOutSince) {
        return StaleRules.reasons(created, evaluated, rolledOutSince, NOW, UNUSED, ROLLED);
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void notEvaluatedForThirtyDays() {
        List<String> stale = List.of(StaleRules.NOT_EVALUATED);

        assertEquals(List.of(), reasons(daysAgo(100), daysAgo(10), null));
        assertEquals(stale, reasons(daysAgo(100), daysAgo(31), null));
        assertEquals(stale, reasons(daysAgo(100), daysAgo(30), null));                       // exactly 30 days
        assertEquals(List.of(), reasons(daysAgo(100), daysAgo(30).plusSeconds(60), null));   // a minute short

        // never evaluated: the creation time counts
        assertEquals(stale, reasons(daysAgo(31), null, null));
        assertEquals(List.of(), reasons(daysAgo(29), null, null));
    }

    @Test
    void fullyRolledOutForFourteenDays() {
        List<String> stale = List.of(StaleRules.FULLY_ROLLED_OUT);
        Instant recent = daysAgo(1);

        assertEquals(stale, reasons(daysAgo(100), recent, daysAgo(15)));
        assertEquals(stale, reasons(daysAgo(100), recent, daysAgo(14)));
        assertEquals(List.of(), reasons(daysAgo(100), recent, daysAgo(13)));
        assertEquals(List.of(), reasons(daysAgo(100), recent, null));
    }

    @Test
    void aFlagCanBeStaleForBothReasons() {
        assertEquals(List.of(StaleRules.NOT_EVALUATED, StaleRules.FULLY_ROLLED_OUT),
                reasons(daysAgo(100), daysAgo(40), daysAgo(20)));
    }

    @Test
    void fullyRolledOutMeansKillSwitchOffAndHundredPercent() throws Exception {
        assertTrue(StaleRules.fullyRolledOut(
                json("{\"killSwitchOn\":false,\"rollout\":{\"variation\":\"on\",\"percent\":100}}")));
        assertTrue(StaleRules.fullyRolledOut(
                json("{\"killSwitchOn\":false,\"rollout\":{\"variation\":\"on\",\"percent\":100.0}}")));

        assertFalse(StaleRules.fullyRolledOut(
                json("{\"killSwitchOn\":false,\"rollout\":{\"variation\":\"on\",\"percent\":99.9}}")));
        assertFalse(StaleRules.fullyRolledOut(
                json("{\"killSwitchOn\":true,\"rollout\":{\"variation\":\"on\",\"percent\":100}}")));
        assertFalse(StaleRules.fullyRolledOut(json("{\"killSwitchOn\":false,\"rollout\":null}")));
        assertFalse(StaleRules.fullyRolledOut(json("{\"killSwitchOn\":false}")));
    }
}