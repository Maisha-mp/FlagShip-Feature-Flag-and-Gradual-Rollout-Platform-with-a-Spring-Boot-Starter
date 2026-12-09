package com.flagship.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.server.api.UsageController;
import com.flagship.server.repository.GoalEventRepository;
import com.flagship.server.repository.UsageExposureRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** FR8: the usage ingest endpoint (token check, validation, all-or-nothing storing). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ingest;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1",
        "flagship.ingest-token=test-ingest-token"
})
class UsageIngestTest {

    private static final String TOKEN = "test-ingest-token";
    private static final String HASH = "a".repeat(64);
    private static final String URL_PATH = "/api/projects/ingest-a/usage";

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    UsageExposureRepository exposures;

    @Autowired
    GoalEventRepository goals;

    private final ObjectMapper mapper = new ObjectMapper();

    private static String exposure(String hash) {
        return "{\"type\":\"EXPOSURE\",\"flagKey\":\"new-checkout\",\"variation\":\"on\","
                + "\"userHash\":\"" + hash + "\",\"at\":\"2026-12-09T10:00:00Z\"}";
    }

    private static String goal(String goalName, String hash) {
        String name = goalName == null ? "null" : "\"" + goalName + "\"";
        return "{\"type\":\"GOAL\",\"goal\":" + name + ",\"userHash\":\"" + hash
                + "\",\"at\":\"2026-12-09T10:05:00Z\"}";
    }

    private static String batch(String environment, String... events) {
        return "{\"environment\":\"" + environment + "\",\"events\":[" + String.join(",", events) + "]}";
    }

    private ResponseEntity<String> post(String token, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("X-Ingest-Token", token);
        }
        return rest.exchange("http://localhost:" + port + URL_PATH, HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
    }

    @Test
    void aValidBatchIsStored() throws Exception {
        long exposuresBefore = exposures.count();
        long goalsBefore = goals.count();

        ResponseEntity<String> response = post(TOKEN,
                batch("PRODUCTION", exposure(HASH), goal("purchase", HASH)));

        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals(2, mapper.readTree(response.getBody()).get("accepted").asInt());
        assertEquals(exposuresBefore + 1, exposures.count());
        assertEquals(goalsBefore + 1, goals.count());
    }

    @Test
    void aWrongOrMissingTokenIsRefusedAndNothingIsStored() {
        long before = exposures.count();
        String body = batch("PRODUCTION", exposure(HASH));

        assertEquals(HttpStatus.UNAUTHORIZED, post("wrong-token", body).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, post(null, body).getStatusCode());
        assertEquals(before, exposures.count());
    }

    @Test
    void withoutAConfiguredTokenEveryRequestIsRefused() {
        UsageController noToken = new UsageController(null, "");
        assertEquals(HttpStatus.UNAUTHORIZED, noToken.ingest("p", "anything", null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, noToken.ingest("p", "", null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, noToken.ingest("p", null, null).getStatusCode());
    }

    @Test
    void invalidEventsAreRejectedWith400() {
        long before = exposures.count();

        // a user hash that is not SHA-256 hex
        assertEquals(HttpStatus.BAD_REQUEST,
                post(TOKEN, batch("PRODUCTION", exposure("not-a-hash"))).getStatusCode());
        // an unknown event type
        assertEquals(HttpStatus.BAD_REQUEST, post(TOKEN, batch("PRODUCTION",
                "{\"type\":\"CLICK\",\"userHash\":\"" + HASH + "\"}")).getStatusCode());
        // an unknown environment
        assertEquals(HttpStatus.BAD_REQUEST,
                post(TOKEN, batch("MOON", exposure(HASH))).getStatusCode());
        // a goal event without a goal name
        assertEquals(HttpStatus.BAD_REQUEST,
                post(TOKEN, batch("PRODUCTION", goal(null, HASH))).getStatusCode());

        assertEquals(before, exposures.count());
    }

    @Test
    void moreThan1000EventsAreRejected() {
        long before = exposures.count();
        StringBuilder events = new StringBuilder();
        for (int i = 0; i < 1001; i++) {
            if (i > 0) {
                events.append(',');
            }
            events.append(exposure(HASH));
        }
        String body = "{\"environment\":\"PRODUCTION\",\"events\":[" + events + "]}";

        assertEquals(HttpStatus.BAD_REQUEST, post(TOKEN, body).getStatusCode());
        assertEquals(before, exposures.count());
    }

    @Test
    void oneInvalidEventRejectsTheWholeBatch() {
        long exposuresBefore = exposures.count();
        long goalsBefore = goals.count();

        ResponseEntity<String> response = post(TOKEN,
                batch("PRODUCTION", exposure(HASH), goal("purchase", HASH), exposure("bad")));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(exposuresBefore, exposures.count());
        assertEquals(goalsBefore, goals.count());
    }
}