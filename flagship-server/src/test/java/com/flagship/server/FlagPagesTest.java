package com.flagship.server;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** FR10 part 2a: the create-flag page and the environment editor. Same settings as WebUiTest, so one shared context. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:webui;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1"
})
@AutoConfigureMockMvc
class FlagPagesTest {

    private static final String RULES = "[{\"id\":\"r1\",\"variation\":\"on\",\"condition\":{\"type\":\"condition\","
            + "\"attribute\":\"country\",\"operator\":\"IN\",\"values\":[\"BD\",\"IN\"]}}]";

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
        for (String user : List.of("alice", "eddie", "vera")) {
            api.ensureUser(user);
        }
    }

    private static RequestPostProcessor as(String name) {
        return user(name).roles("USER");
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return mapper.readTree(response.getBody());
    }

    /** alice (ADMIN) creates the project and a flag "edit-flag"; eddie is an EDITOR, vera a VIEWER. */
    private void projectWithFlag(String project) {
        api.createProject(project, "alice");
        api.addMember(project, "eddie", "EDITOR", "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
        api.createFlag(project, "edit-flag", "alice", null);
    }

    private static String editUrl(String project) {
        return "/projects/" + project + "/flags/edit-flag/environments/PRODUCTION/edit";
    }

    /** A save of the environment form: sensible defaults, with the given fields changed. */
    private MockHttpServletRequestBuilder save(String project, String user, Map<String, String> changes) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("offVariation", "off");
        p.put("defaultVariation", "off");
        p.put("userTargets", "");
        p.put("rules", "[]");
        p.put("rolloutVariation", "");
        p.put("rolloutPercent", "");
        p.put("reason", "");
        p.put("applyAt", "");
        p.putAll(changes);
        MockHttpServletRequestBuilder builder = post(editUrl(project)).with(as(user)).with(csrf());
        p.forEach((k, v) -> builder.param(k, v));
        return builder;
    }

    private JsonNode production(String project) throws Exception {
        return json(api.call(HttpMethod.GET, "/api/projects/" + project + "/flags/edit-flag", null, "alice", null))
                .get("environments").get("PRODUCTION");
    }

    private JsonNode productionHistory(String project) throws Exception {
        return json(api.call(HttpMethod.GET,
                "/api/projects/" + project + "/flags/edit-flag/environments/PRODUCTION/versions",
                null, "alice", null));
    }

    @Test
    void anEditorCanCreateAFlagFromThePage() throws Exception {
        api.createProject("fp-a", "alice");
        api.addMember("fp-a", "eddie", "EDITOR", "alice");
        api.addMember("fp-a", "vera", "VIEWER", "alice");

        mvc.perform(get("/projects/fp-a/new-flag").with(as("vera"))).andExpect(status().isForbidden());
        mvc.perform(get("/projects/fp-a/new-flag").with(as("eddie")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Create flag")));

        mvc.perform(post("/projects/fp-a/flags").param("flagKey", "page-flag").param("name", "Page flag")
                        .param("type", "BOOLEAN").param("variations", "on = true\noff = false")
                        .param("defaultVariation", "off").param("offVariation", "off").param("reason", "first")
                        .with(as("vera")).with(csrf()))
                .andExpect(status().isForbidden());

        mvc.perform(post("/projects/fp-a/flags").param("flagKey", "page-flag").param("name", "Page flag")
                        .param("type", "BOOLEAN").param("variations", "on = true\noff = false")
                        .param("defaultVariation", "off").param("offVariation", "off").param("reason", "first")
                        .with(as("eddie")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/fp-a/flags/page-flag"))
                .andExpect(flash().attributeExists("message"));

        JsonNode flag = json(api.call(HttpMethod.GET, "/api/projects/fp-a/flags/page-flag", null, "alice", null));
        assertEquals("BOOLEAN", flag.get("type").asText());
        assertTrue(flag.get("variations").get("on").asBoolean());
        assertFalse(flag.get("variations").get("off").asBoolean());
        assertTrue(flag.get("environments").has("DEVELOPMENT"));
        assertTrue(flag.get("environments").has("STAGING"));
        assertTrue(flag.get("environments").has("PRODUCTION"));

        JsonNode history = json(api.call(HttpMethod.GET,
                "/api/projects/fp-a/flags/page-flag/environments/PRODUCTION/versions", null, "alice", null));
        assertEquals(1, history.size());
        assertEquals("eddie", history.get(0).get("author").asText());
        assertEquals("first", history.get(0).get("reason").asText());
    }

    @Test
    void aBadNewFlagShowsTheFormAgainWithTheError() throws Exception {
        api.createProject("fp-b", "alice");

        // a value that does not fit the type: the page comes back (200) with the message and the typed key
        mvc.perform(post("/projects/fp-b/flags").param("flagKey", "bad-bool").param("name", "Bad")
                        .param("type", "BOOLEAN").param("variations", "on = yes\noff = no")
                        .param("defaultVariation", "off").param("offVariation", "off")
                        .with(as("alice")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")))
                .andExpect(content().string(containsString("needs true or false")))
                .andExpect(content().string(containsString("bad-bool")));

        // a duplicate key is refused with a message
        mvc.perform(post("/projects/fp-b/flags").param("flagKey", "dup-flag").param("name", "Dup")
                        .param("type", "BOOLEAN").param("variations", "on = true\noff = false")
                        .param("defaultVariation", "off").param("offVariation", "off")
                        .with(as("alice")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/projects/fp-b/flags").param("flagKey", "dup-flag").param("name", "Dup")
                        .param("type", "BOOLEAN").param("variations", "on = true\noff = false")
                        .param("defaultVariation", "off").param("offVariation", "off")
                        .with(as("alice")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("already exists")));
    }

    @Test
    void anEditorCanChangeTheWholeEnvironmentConfig() throws Exception {
        projectWithFlag("fp-c");

        mvc.perform(get(editUrl("fp-c")).with(as("vera"))).andExpect(status().isForbidden());
        mvc.perform(get(editUrl("fp-c")).with(as("eddie")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Save changes")));
        mvc.perform(save("fp-c", "vera", Map.of("rules", RULES))).andExpect(status().isForbidden());

        mvc.perform(save("fp-c", "eddie", Map.of(
                        "userTargets", "user-1 = on\nuser-2 = off",
                        "rules", RULES,
                        "rolloutVariation", "on",
                        "rolloutPercent", "10",
                        "reason", "tune")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/fp-c/flags/edit-flag"))
                .andExpect(flash().attributeExists("message"));

        JsonNode prod = production("fp-c");
        assertEquals("on", prod.get("userTargets").get("user-1").asText());
        assertEquals("off", prod.get("userTargets").get("user-2").asText());
        assertEquals(1, prod.get("rules").size());
        assertEquals("r1", prod.get("rules").get(0).get("id").asText());
        assertEquals("on", prod.get("rollout").get("variation").asText());
        assertEquals(10, prod.get("rollout").get("percent").asInt());

        JsonNode history = productionHistory("fp-c");
        assertEquals(2, history.size());
        assertEquals("eddie", history.get(0).get("author").asText());
        assertEquals("tune", history.get(0).get("reason").asText());

        // the form shows what is stored now
        mvc.perform(get(editUrl("fp-c")).with(as("eddie")))
                .andExpect(content().string(containsString("user-1 = on")))
                .andExpect(content().string(containsString("r1")));
    }

    @Test
    void badInputKeepsTheFormAndChangesNothing() throws Exception {
        projectWithFlag("fp-d");

        // not JSON: the page comes back with the text still in the box
        mvc.perform(save("fp-d", "eddie", Map.of("rules", "[not json")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")))
                .andExpect(content().string(containsString("not valid JSON")))
                .andExpect(content().string(containsString("[not json")));

        // an operator that does not exist
        String badOperator = "[{\"id\":\"r1\",\"variation\":\"on\",\"condition\":{\"type\":\"condition\","
                + "\"attribute\":\"a\",\"operator\":\"NOPE\",\"values\":[\"x\"]}}]";
        mvc.perform(save("fp-d", "eddie", Map.of("rules", badOperator)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")));

        // a variation the flag does not have
        mvc.perform(save("fp-d", "eddie", Map.of("defaultVariation", "maybe")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")));

        // percent out of range, and a rollout with only half of its fields
        mvc.perform(save("fp-d", "eddie", Map.of("rolloutVariation", "on", "rolloutPercent", "150")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")));
        mvc.perform(save("fp-d", "eddie", Map.of("rolloutVariation", "on")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"note bad\"")));

        // nothing was saved
        assertFalse(production("fp-d").get("killSwitchOn").asBoolean());
        assertEquals(0, production("fp-d").get("rules").size());
        assertEquals(1, productionHistory("fp-d").size());
    }

    @Test
    void aFutureTimeMakesAScheduledChangeRequest() throws Exception {
        projectWithFlag("fp-e");
        String inOneHour = LocalDateTime.now(ZoneOffset.UTC).plusHours(1).withSecond(0).withNano(0).toString();

        mvc.perform(save("fp-e", "eddie", Map.of("killSwitchOn", "true", "reason", "later", "applyAt", inOneHour)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));

        // the flag has not changed yet
        assertFalse(production("fp-e").get("killSwitchOn").asBoolean());

        JsonNode requests = json(api.call(HttpMethod.GET, "/api/projects/fp-e/change-requests", null,
                "alice", null));
        assertEquals(1, requests.size());
        assertEquals("SCHEDULED", requests.get(0).get("status").asText());
        assertEquals("eddie", requests.get(0).get("author").asText());
        assertFalse(requests.get(0).get("applyAt").isNull());
    }
}