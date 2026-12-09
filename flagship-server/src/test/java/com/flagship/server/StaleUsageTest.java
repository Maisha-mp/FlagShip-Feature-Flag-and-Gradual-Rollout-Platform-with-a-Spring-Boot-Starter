package com.flagship.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.flagship.server.api.StaleFlagResponse;
import com.flagship.server.api.StaleReportResponse;
import com.flagship.server.service.FlagHygieneService;
import com.flagship.server.service.StaleRules;
import java.time.Duration;
import java.time.Instant;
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

/** FR9 with real usage: an exposure keeps a flag from being listed as not evaluated. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:stale-usage;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1",
        "flagship.ingest-token=test-ingest-token-2",
        "flagship.stale.unused-days=30",
        "flagship.stale.rolled-out-days=14"
})
class StaleUsageTest {

    private static final String INGEST_TOKEN = "test-ingest-token-2";
    private static final String PROJECT = "su-a";

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    FlagHygieneService hygiene;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, port);
        api.ensureUser("alice");
    }

    @Test
    void recentExposureKeepsAFlagOutOfTheNotEvaluatedList() {
        api.createProject(PROJECT, "alice");
        api.createFlag(PROJECT, "used-flag", "alice", null);
        api.createFlag(PROJECT, "silent-flag", "alice", null);

        // used-flag was seen 25 days from now. silent-flag was never seen.
        Instant seen = Instant.now().plus(Duration.ofDays(25));
        String event = "{\"type\":\"EXPOSURE\",\"flagKey\":\"used-flag\",\"variation\":\"on\","
                + "\"userHash\":\"" + String.format("%064d", 1) + "\",\"at\":\"" + seen + "\"}";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Ingest-Token", INGEST_TOKEN);
        ResponseEntity<String> r = rest.exchange(
                "http://127.0.0.1:" + port + "/api/projects/" + PROJECT + "/usage",
                HttpMethod.POST,
                new HttpEntity<>("{\"environment\":\"PRODUCTION\",\"events\":[" + event + "]}", headers),
                String.class);
        TestApi.expect(202, r);

        // Checked 31 days from now: silent-flag is past 30 days, used-flag is only 6 days past its last sighting.
        StaleReportResponse report = hygiene.staleReport(PROJECT, Instant.now().plus(Duration.ofDays(31)));

        StaleFlagResponse silent = find(report, "silent-flag");
        assertTrue(silent != null && silent.reasons().contains(StaleRules.NOT_EVALUATED));
        assertFalse(find(report, "used-flag") != null
                && find(report, "used-flag").reasons().contains(StaleRules.NOT_EVALUATED));
    }

    private static StaleFlagResponse find(StaleReportResponse report, String key) {
        for (StaleFlagResponse f : report.flags()) {
            if (f.key().equals(key)) {
                return f;
            }
        }
        return null;
    }
}