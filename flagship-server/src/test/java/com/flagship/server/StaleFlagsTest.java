package com.flagship.server;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * FR9 end to end: the stale-flag endpoint and page with real entries. Both limits are set to 0 days in this
 * test only, so a flag is stale at once. (The 30 and 14 day limits themselves are tested in StaleRulesTest.)
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:stale;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1",
        "flagship.stale.unused-days=0",
        "flagship.stale.rolled-out-days=0"
})
@AutoConfigureMockMvc
class StaleFlagsTest {

    private static final String FULLY_ROLLED_OUT = "{\"killSwitchOn\":false,\"offVariation\":\"off\","
            + "\"defaultVariation\":\"off\",\"userTargets\":{},\"rules\":[],"
            + "\"rollout\":{\"variation\":\"on\",\"percent\":100}}";

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    MockMvc mvc;

    private final ObjectMapper mapper = new ObjectMapper();
    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, port);
        api.ensureUser("alice");
        api.ensureUser("vera");
    }

    private static RequestPostProcessor as(String name) {
        return user(name).roles("USER");
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return mapper.readTree(response.getBody());
    }

    /** Project sf-x with plain-flag and done-flag (rolled out to 100% in PRODUCTION); alice owns both. */
    private void projectWithTwoFlags(String project) {
        api.createProject(project, "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
        api.createFlag(project, "plain-flag", "alice", null);
        api.createFlag(project, "done-flag", "alice", null);
        TestApi.expect(200, api.call(HttpMethod.PUT,
                "/api/projects/" + project + "/flags/done-flag/environments/PRODUCTION",
                FULLY_ROLLED_OUT, "alice", "ship it to everybody"));
    }

    private JsonNode staleFlag(JsonNode report, String key) {
        for (JsonNode f : report.get("flags")) {
            if (f.get("key").asText().equals(key)) {
                return f;
            }
        }
        throw new AssertionError("flag " + key + " is not in the stale list");
    }

    private static List<String> reasons(JsonNode flag) {
        List<String> out = new ArrayList<>();
        flag.get("reasons").forEach(r -> out.add(r.asText()));
        return out;
    }

    @Test
    void staleFlagsAreListedWithTheirOwnersAndReasons() throws Exception {
        projectWithTwoFlags("sf-a");
        String stale = "/api/projects/sf-a/stale-flags";

        JsonNode report = json(api.call(HttpMethod.GET, stale, null, "vera", null));
        assertEquals(0, report.get("unusedDays").asInt());
        assertEquals(2, report.get("flags").size());

        JsonNode plain = staleFlag(report, "plain-flag");
        assertEquals("alice", plain.get("owner").asText());
        assertEquals(List.of("NOT_EVALUATED"), reasons(plain));
        assertTrue(plain.get("lastEvaluatedAt").isNull());
        assertTrue(plain.get("fullyRolledOutSince").isNull());

        JsonNode done = staleFlag(report, "done-flag");
        assertEquals("alice", done.get("owner").asText());
        assertEquals(List.of("NOT_EVALUATED", "FULLY_ROLLED_OUT"), reasons(done));
        assertFalse(done.get("fullyRolledOutSince").isNull());

        // taking the rollout back ends the "fully rolled out" run
        TestApi.expect(200, api.call(HttpMethod.PUT, "/api/projects/sf-a/flags/done-flag/environments/PRODUCTION",
                TestApi.envJson(false, "off"), "alice", "back to normal"));
        JsonNode after = json(api.call(HttpMethod.GET, stale, null, "vera", null));
        assertEquals(List.of("NOT_EVALUATED"), reasons(staleFlag(after, "done-flag")));
        assertTrue(staleFlag(after, "done-flag").get("fullyRolledOutSince").isNull());
    }

    @Test
    void theStalePageListsThemWithTheirOwners() throws Exception {
        projectWithTwoFlags("sf-b");

        mvc.perform(get("/projects/sf-b/stale-flags").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("plain-flag")))
                .andExpect(content().string(containsString("done-flag")))
                .andExpect(content().string(containsString("alice")))
                .andExpect(content().string(containsString("not evaluated for 0 days")))
                .andExpect(content().string(containsString("fully rolled out in PRODUCTION since")))
                .andExpect(content().string(containsString("no usage reported yet")));
    }
}