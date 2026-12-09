package com.flagship.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** FR8 end to end: usage events go in through the ingest endpoint, the experiment endpoint reads them back. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:experiment;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1",
        "flagship.ingest-token=test-ingest-token-1"
})
class ExperimentTest {

    private static final String FLAG = "checkout";
    private static final String INGEST_TOKEN = "test-ingest-token-1";
    private static final Instant BASE = Instant.parse("2026-12-01T10:00:00Z");

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    private final ObjectMapper mapper = new ObjectMapper();
    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, port);
        api.ensureUser("alice");
        api.ensureUser("vera");
    }

    @Test
    void experimentCountsUsersConversionsAndComparesThem() throws Exception {
        String project = "exp-a";
        api.createProject(project, "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
        api.createFlag(project, FLAG, "alice", null);

        // control "off": 100 users, 10 of them buy. treatment "on": 100 users, 30 of them buy.
        List<String> events = new ArrayList<>();
        addExposures(events, "off", 1, 100);
        addExposures(events, "on", 101, 200);
        addGoals(events, 1, 10);
        addGoals(events, 101, 130);
        ingest(project, events);

        JsonNode root = experiment(project, "purchase");

        JsonNode control = variation(root, "off");
        assertEquals(100, control.get("users").asLong());
        assertEquals(10, control.get("converted").asLong());
        assertEquals(0.1, control.get("conversionRate").asDouble(), 1e-9);

        JsonNode treatment = variation(root, "on");
        assertEquals(100, treatment.get("users").asLong());
        assertEquals(30, treatment.get("converted").asLong());
        assertEquals(0.3, treatment.get("conversionRate").asDouble(), 1e-9);

        // No rollout is set, so there is no split to check.
        assertTrue(root.get("sampleRatio").isNull());
        assertTrue(root.get("note").asText().contains("No rollout"));

        JsonNode comparisons = root.get("comparisons");
        assertEquals(1, comparisons.size());
        JsonNode c = comparisons.get(0);
        assertEquals("off", c.get("control").asText());
        assertEquals("on", c.get("treatment").asText());
        assertEquals(0.2, c.get("absoluteDifference").asDouble(), 1e-9);
        assertEquals(3.54, c.get("zScore").asDouble(), 0.01);
        assertTrue(c.get("pValue").asDouble() < 0.001, "p = " + c.get("pValue"));
    }

    @Test
    void experimentWithNoExposuresSaysSo() throws Exception {
        String project = "exp-b";
        api.createProject(project, "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
        api.createFlag(project, FLAG, "alice", null);

        JsonNode root = experiment(project, "purchase");

        assertEquals(0, variation(root, "off").get("users").asLong());
        assertEquals(0, variation(root, "on").get("users").asLong());
        assertTrue(root.get("note").asText().contains("No exposures"));
        assertEquals(1.0, root.get("comparisons").get(0).get("pValue").asDouble(), 1e-12);
    }

    // ---------- helpers ----------

    private JsonNode experiment(String project, String goal) throws Exception {
        ResponseEntity<String> r = api.call(HttpMethod.GET,
                "/api/projects/" + project + "/flags/" + FLAG + "/experiment?env=PRODUCTION&goal=" + goal,
                null, "vera", null);
        TestApi.expect(200, r);
        return mapper.readTree(r.getBody());
    }

    private static JsonNode variation(JsonNode root, String name) {
        for (JsonNode v : root.get("variations")) {
            if (v.get("variation").asText().equals(name)) {
                return v;
            }
        }
        throw new AssertionError("no variation named " + name);
    }

    private void ingest(String project, List<String> events) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Ingest-Token", INGEST_TOKEN);
        String body = "{\"environment\":\"PRODUCTION\",\"events\":[" + String.join(",", events) + "]}";
        ResponseEntity<String> r = rest.exchange(
                "http://127.0.0.1:" + port + "/api/projects/" + project + "/usage",
                HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
        TestApi.expect(202, r);
    }

    private static void addExposures(List<String> out, String variation, int from, int to) {
        for (int i = from; i <= to; i++) {
            out.add(event("EXPOSURE", variation, null, hash(i), BASE));
        }
    }

    private static void addGoals(List<String> out, int from, int to) {
        for (int i = from; i <= to; i++) {
            out.add(event("GOAL", null, "purchase", hash(i), BASE.plusSeconds(60)));
        }
    }

    private static String event(String type, String variation, String goal, String userHash, Instant at) {
        return "{\"type\":\"" + type + "\",\"flagKey\":\"" + FLAG + "\""
                + (variation == null ? "" : ",\"variation\":\"" + variation + "\"")
                + (goal == null ? "" : ",\"goal\":\"" + goal + "\"")
                + ",\"userHash\":\"" + userHash + "\",\"at\":\"" + at + "\"}";
    }

    /** A 64-character stand-in for a SHA-256 hash, unique per number. */
    private static String hash(int i) {
        return String.format("%064d", i);
    }
}