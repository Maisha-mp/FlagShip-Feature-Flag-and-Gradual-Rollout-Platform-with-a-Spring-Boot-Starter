package com.flagship.server;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** FR10 part 2c: the history page (diff, restore) and the change-requests page. Same settings as WebUiTest. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:webui;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1"
})
@AutoConfigureMockMvc
class ChangeControlPagesTest {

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
        for (String user : List.of("alice", "eddie", "vera", "nina")) {
            api.ensureUser(user);
        }
    }

    private static RequestPostProcessor as(String name) {
        return user(name).roles("USER");
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return mapper.readTree(response.getBody());
    }

    /** alice creates the project (ADMIN); eddie is an EDITOR, vera a VIEWER. nina is not a member. */
    private void projectWithTeam(String project) {
        api.createProject(project, "alice");
        api.addMember(project, "eddie", "EDITOR", "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
    }

    private static String historyUrl(String project) {
        return "/projects/" + project + "/flags/hist-flag/environments/PRODUCTION/history";
    }

    private static MockHttpServletRequestBuilder restore(String project, String user, int version, String reason) {
        return post("/projects/" + project + "/flags/hist-flag/environments/PRODUCTION/versions/"
                + version + "/restore").param("reason", reason).with(as(user)).with(csrf());
    }

    private MockHttpServletRequestBuilder decide(String project, long id, String action, String user) {
        return post("/projects/" + project + "/change-requests/" + id + "/" + action)
                .with(as(user)).with(csrf());
    }

    /** The id of the change request with this reason, as the API lists them. */
    private long requestId(String project, String reason) throws Exception {
        for (JsonNode r : json(api.call(HttpMethod.GET, "/api/projects/" + project + "/change-requests",
                null, "alice", null))) {
            if (r.get("reason").asText().equals(reason)) {
                return r.get("id").asLong();
            }
        }
        throw new AssertionError("no change request with reason " + reason);
    }

    private JsonNode changeRequest(String project, long id) throws Exception {
        return json(api.call(HttpMethod.GET, "/api/projects/" + project + "/change-requests/" + id,
                null, "alice", null));
    }

    @Test
    void theHistoryPageShowsDiffsAndRestoresOneVersion() throws Exception {
        projectWithTeam("hs-a");
        api.createFlag("hs-a", "hist-flag", "alice", null);
        String prod = "/api/projects/hs-a/flags/hist-flag/environments/PRODUCTION";
        TestApi.expect(200, api.call(HttpMethod.PUT, prod, TestApi.envJson(true, "off"), "eddie", "incident"));
        TestApi.expect(200, api.call(HttpMethod.PUT, prod, TestApi.envJson(false, "off"), "eddie", "all clear"));

        // a non-member is refused; a viewer reads but sees no restore buttons
        mvc.perform(get(historyUrl("hs-a")).with(as("nina"))).andExpect(status().isForbidden());
        mvc.perform(get(historyUrl("hs-a")).with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("incident")))
                .andExpect(content().string(containsString("all clear")))
                .andExpect(content().string(containsString("killSwitchOn")))
                .andExpect(content().string(not(containsString("Restore"))));
        mvc.perform(get(historyUrl("hs-a")).with(as("eddie")))
                .andExpect(content().string(containsString("Restore")));

        // comparing two versions, and a version that does not exist
        mvc.perform(get(historyUrl("hs-a")).param("from", "1").param("to", "2").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Changes from version 1 to version 2")))
                .andExpect(content().string(containsString("killSwitchOn")));
        mvc.perform(get(historyUrl("hs-a")).param("from", "1").param("to", "99").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No version 99")));

        // restoring: a viewer is refused, an editor puts version 2 (kill switch on) back in one action
        mvc.perform(restore("hs-a", "vera", 2, "")).andExpect(status().isForbidden());
        mvc.perform(restore("hs-a", "eddie", 2, "back to the incident state"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(historyUrl("hs-a")))
                .andExpect(flash().attributeExists("message"));

        JsonNode history = json(api.call(HttpMethod.GET, prod + "/versions", null, "alice", null));
        assertEquals(4, history.size());
        assertEquals(2, history.get(0).get("restoredFrom").asInt());
        assertEquals("eddie", history.get(0).get("author").asText());
        assertEquals(true, json(api.call(HttpMethod.GET, "/api/projects/hs-a/flags/hist-flag", null, "alice", null))
                .get("environments").get("PRODUCTION").get("killSwitchOn").asBoolean());

        // a version that does not exist shows an error and changes nothing
        mvc.perform(restore("hs-a", "eddie", 99, ""))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        assertEquals(4, json(api.call(HttpMethod.GET, prod + "/versions", null, "alice", null)).size());
    }

    @Test
    void changeRequestsCanBeDecidedFromThePage() throws Exception {
        projectWithTeam("cr-a");
        api.addMember("cr-a", "nina", "APPROVER", "alice");
        api.createFlag("cr-a", "cr-flag", "alice", null);
        TestApi.expect(200, api.call(HttpMethod.PUT, "/api/projects/cr-a/settings",
                "{\"requireApproval\":true}", "alice", null));

        String prod = "/api/projects/cr-a/flags/cr-flag/environments/PRODUCTION";
        String change = TestApi.envJson(true, "off");
        TestApi.expect(202, api.call(HttpMethod.PUT, prod, change, "eddie", "needs look"));
        TestApi.expect(202, api.call(HttpMethod.PUT, prod, change, "alice", "alice change"));
        TestApi.expect(202, api.call(HttpMethod.PUT, prod, change, "eddie", "oops"));
        long r1 = requestId("cr-a", "needs look");
        long r2 = requestId("cr-a", "alice change");
        long r3 = requestId("cr-a", "oops");

        // who sees which buttons
        mvc.perform(get("/projects/cr-a/change-requests").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("needs look")))
                .andExpect(content().string(not(containsString("Approve"))))
                .andExpect(content().string(not(containsString("Cancel request"))));
        mvc.perform(get("/projects/cr-a/change-requests").with(as("eddie")))
                .andExpect(content().string(containsString("Cancel request")))
                .andExpect(content().string(not(containsString("Approve"))));
        mvc.perform(get("/projects/cr-a/change-requests").with(as("nina")))
                .andExpect(content().string(containsString("Approve")))
                .andExpect(content().string(containsString("Reject")));

        // an editor cannot decide; an approver cannot approve their own request
        mvc.perform(decide("cr-a", r1, "approve", "eddie")).andExpect(status().isForbidden());
        mvc.perform(decide("cr-a", r2, "approve", "alice"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        assertEquals("PENDING_APPROVAL", changeRequest("cr-a", r2).get("status").asText());

        // a second person approves: the change is applied with the original author
        mvc.perform(decide("cr-a", r1, "approve", "nina"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/cr-a/change-requests"))
                .andExpect(flash().attributeExists("message"));
        assertEquals("APPLIED", changeRequest("cr-a", r1).get("status").asText());
        assertEquals(true, json(api.call(HttpMethod.GET, "/api/projects/cr-a/flags/cr-flag", null, "alice", null))
                .get("environments").get("PRODUCTION").get("killSwitchOn").asBoolean());
        JsonNode history = json(api.call(HttpMethod.GET, prod + "/versions", null, "alice", null));
        assertEquals(2, history.size());
        assertEquals("eddie", history.get(0).get("author").asText());

        // rejecting with a note
        mvc.perform(decide("cr-a", r2, "reject", "nina").param("note", "no"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));
        assertEquals("REJECTED", changeRequest("cr-a", r2).get("status").asText());
        assertEquals("no", changeRequest("cr-a", r2).get("decisionNote").asText());

        // only the author can cancel
        mvc.perform(decide("cr-a", r3, "cancel", "nina"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        assertEquals("PENDING_APPROVAL", changeRequest("cr-a", r3).get("status").asText());
        mvc.perform(decide("cr-a", r3, "cancel", "eddie"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));
        assertEquals("CANCELLED", changeRequest("cr-a", r3).get("status").asText());

        // the status filter
        mvc.perform(get("/projects/cr-a/change-requests").param("status", "APPLIED").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("needs look")))
                .andExpect(content().string(not(containsString("alice change"))));
    }

    @Test
    void theFlagAndProjectPagesLinkToTheNewPages() throws Exception {
        projectWithTeam("hs-b");
        api.createFlag("hs-b", "hist-flag", "alice", null);

        mvc.perform(get("/projects/hs-b/flags/hist-flag").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(historyUrl("hs-b"))));
        mvc.perform(get("/projects/hs-b").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/projects/hs-b/change-requests")));
    }
}