package com.flagship.server;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** FR9 and FR10: flag owner, evaluation preview page and the (empty) stale list. Same settings as WebUiTest. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:webui;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1"
})
@AutoConfigureMockMvc
class HygienePagesTest {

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

    private String ownerOf(String project, String flag) throws Exception {
        return json(api.call(HttpMethod.GET, "/api/projects/" + project + "/flags/" + flag + "/owner",
                null, "vera", null)).get("owner").asText();
    }

    /**
     * Evaluates through the API and through the page, and checks that the page shows every field
     * of the API's answer. Returns the API's answer.
     */
    private JsonNode assertPageShowsApiResult(String userKey, String attributeLines, String attributesJson)
            throws Exception {
        JsonNode expected = json(api.call(HttpMethod.POST,
                "/api/projects/pv-a/flags/pv-flag/evaluate?env=PRODUCTION",
                "{\"userKey\":\"" + userKey + "\",\"attributes\":" + attributesJson + "}", "vera", null));
        String page = mvc.perform(post("/projects/pv-a/flags/pv-flag/preview")
                        .param("env", "PRODUCTION").param("userKey", userKey).param("attributes", attributeLines)
                        .with(as("vera")).with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        expected.fields().forEachRemaining(e -> {
            if (e.getValue().isValueNode() && !e.getValue().isNull()) {
                assertTrue(page.contains(e.getKey()), "the page does not show the field " + e.getKey());
                assertTrue(page.contains(e.getValue().asText()),
                        "the page does not show the value " + e.getValue().asText());
            }
        });
        return expected;
    }

    @Test
    void theOwnerIsTheCreatorAndCanBeChanged() throws Exception {
        projectWithTeam("hy-a");
        api.createFlag("hy-a", "hy-flag", "eddie", null);
        String ownerUrl = "/api/projects/hy-a/flags/hy-flag/owner";

        // the creator owns a new flag; a viewer may look but not change; the new owner must be a real user
        assertEquals("eddie", ownerOf("hy-a", "hy-flag"));
        TestApi.expect(403, api.call(HttpMethod.PUT, ownerUrl, "{\"owner\":\"alice\"}", "vera", null));
        TestApi.expect(400, api.call(HttpMethod.PUT, ownerUrl, "{\"owner\":\"nobody-here\"}", "alice", null));
        TestApi.expect(400, api.call(HttpMethod.PUT, ownerUrl, "{\"owner\":\"  \"}", "alice", null));
        TestApi.expect(200, api.call(HttpMethod.PUT, ownerUrl, "{\"owner\":\"vera\"}", "alice", null));
        assertEquals("vera", ownerOf("hy-a", "hy-flag"));

        // the same from the page
        mvc.perform(post("/projects/hy-a/flags/hy-flag/owner").param("owner", "alice").with(as("vera")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/projects/hy-a/flags/hy-flag/owner").param("owner", "nobody-here")
                        .with(as("eddie")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        mvc.perform(post("/projects/hy-a/flags/hy-flag/owner").param("owner", "alice").with(as("eddie")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/hy-a/flags/hy-flag"))
                .andExpect(flash().attributeExists("message"));
        assertEquals("alice", ownerOf("hy-a", "hy-flag"));

        // the flag page shows the owner; only editors get the form
        mvc.perform(get("/projects/hy-a/flags/hy-flag").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Owner")))
                .andExpect(content().string(containsString("alice")))
                .andExpect(content().string(not(containsString("Change owner"))));
        mvc.perform(get("/projects/hy-a/flags/hy-flag").with(as("eddie")))
                .andExpect(content().string(containsString("Change owner")));
    }

    @Test
    void thePreviewPageShowsTheSameResultAsTheApi() throws Exception {
        projectWithTeam("pv-a");
        api.createFlag("pv-a", "pv-flag", "alice", null);
        String config = "{\"killSwitchOn\":false,\"offVariation\":\"off\",\"defaultVariation\":\"off\","
                + "\"userTargets\":{\"user-1\":\"on\"},"
                + "\"rules\":[{\"id\":\"r1\",\"variation\":\"on\",\"condition\":{\"type\":\"condition\","
                + "\"attribute\":\"country\",\"operator\":\"IN\",\"values\":[\"BD\"]}}],\"rollout\":null}";
        TestApi.expect(200, api.call(HttpMethod.PUT, "/api/projects/pv-a/flags/pv-flag/environments/PRODUCTION",
                config, "eddie", null));

        mvc.perform(get("/projects/pv-a/flags/pv-flag/preview").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Evaluate")));
        mvc.perform(get("/projects/pv-a/flags/pv-flag/preview").with(as("nina"))).andExpect(status().isForbidden());

        // a targeted user, a user matched by the rule and a user who gets the default: page equals API
        JsonNode targeted = assertPageShowsApiResult("user-1", "", "{}");
        JsonNode byRule = assertPageShowsApiResult("user-2", "country = BD", "{\"country\":\"BD\"}");
        JsonNode byDefault = assertPageShowsApiResult("user-3", "country = US", "{\"country\":\"US\"}");
        assertNotEquals(targeted, byDefault);
        assertNotEquals(byRule, byDefault);

        // a missing user key shows the form again with a message
        mvc.perform(post("/projects/pv-a/flags/pv-flag/preview").param("env", "PRODUCTION").param("userKey", " ")
                        .with(as("vera")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Enter a user key")));
    }

    @Test
    void theStaleListStartsEmptyAndThePagesLinkToIt() throws Exception {
        projectWithTeam("hy-b");
        api.createFlag("hy-b", "hy-flag", "alice", null);

        // a flag created just now is not stale with the default limits (30 and 14 days)
        JsonNode report = json(api.call(HttpMethod.GET, "/api/projects/hy-b/stale-flags", null, "vera", null));
        assertEquals(0, report.get("flags").size());
        assertEquals(30, report.get("unusedDays").asInt());
        assertEquals(14, report.get("rolledOutDays").asInt());
        TestApi.expect(403, api.call(HttpMethod.GET, "/api/projects/hy-b/stale-flags", null, "nina", null));

        mvc.perform(get("/projects/hy-b/stale-flags").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No stale flags")));
        mvc.perform(get("/projects/hy-b/stale-flags").with(as("nina"))).andExpect(status().isForbidden());

        mvc.perform(get("/projects/hy-b").with(as("vera")))
                .andExpect(content().string(containsString("/projects/hy-b/stale-flags")));
        mvc.perform(get("/projects/hy-b/flags/hy-flag").with(as("vera")))
                .andExpect(content().string(containsString("/projects/hy-b/flags/hy-flag/preview")));
    }
}