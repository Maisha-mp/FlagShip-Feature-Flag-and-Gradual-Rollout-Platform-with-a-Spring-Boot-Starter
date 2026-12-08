package com.flagship.server;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

/** FR10 part 2b: the segment pages, the project settings page and the members page. Same settings as WebUiTest. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:webui;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1"
})
@AutoConfigureMockMvc
class AdminPagesTest {

    private static final String CONDITION = "{\"type\":\"condition\",\"attribute\":\"country\","
            + "\"operator\":\"IN\",\"values\":[\"BD\",\"IN\"]}";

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

    /** alice creates the project (ADMIN); eddie is an EDITOR, vera a VIEWER. */
    private void projectWithTeam(String project) {
        api.createProject(project, "alice");
        api.addMember(project, "eddie", "EDITOR", "alice");
        api.addMember(project, "vera", "VIEWER", "alice");
    }

    private MockHttpServletRequestBuilder saveSegment(String project, String user, String key, String name,
                                                      String condition, boolean creating) {
        return post("/projects/" + project + "/segments")
                .param("segmentKey", key).param("name", name).param("condition", condition)
                .param("creating", String.valueOf(creating))
                .with(as(user)).with(csrf());
    }

    private MockHttpServletRequestBuilder setMember(String project, String user, String username, String role) {
        return post("/projects/" + project + "/members")
                .param("username", username).param("role", role)
                .with(as(user)).with(csrf());
    }

    /** The role of a member as the API reports it, or null when the person is not a member. */
    private String roleOf(String project, String name) throws Exception {
        for (JsonNode m : json(api.call(HttpMethod.GET, "/api/projects/" + project + "/members",
                null, "alice", null))) {
            if (m.get("username").asText().equals(name)) {
                return m.get("role").asText();
            }
        }
        return null;
    }

    @Test
    void segmentsCanBeManagedFromThePages() throws Exception {
        projectWithTeam("sg-a");

        // who may look, who may change
        mvc.perform(get("/projects/sg-a/segments").with(as("vera"))).andExpect(status().isOk());
        mvc.perform(get("/projects/sg-a/segments").with(as("nina"))).andExpect(status().isForbidden());
        mvc.perform(get("/projects/sg-a/segments/new").with(as("vera"))).andExpect(status().isForbidden());
        mvc.perform(get("/projects/sg-a/segments/new").with(as("eddie")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Save segment")));
        mvc.perform(saveSegment("sg-a", "vera", "south-asia", "South Asia", CONDITION, true))
                .andExpect(status().isForbidden());

        // an editor creates a segment
        mvc.perform(saveSegment("sg-a", "eddie", "south-asia", "South Asia", CONDITION, true))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/sg-a/segments"))
                .andExpect(flash().attributeExists("message"));
        JsonNode seg = json(api.call(HttpMethod.GET, "/api/projects/sg-a/segments/south-asia", null, "alice", null));
        assertEquals("South Asia", seg.get("name").asText());
        assertEquals("IN", seg.get("condition").get("operator").asText());

        // the list and the edit page show it
        mvc.perform(get("/projects/sg-a/segments").with(as("vera")))
                .andExpect(content().string(containsString("south-asia")))
                .andExpect(content().string(containsString("South Asia")));
        mvc.perform(get("/projects/sg-a/segments/south-asia/edit").with(as("eddie")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("BD")))
                .andExpect(content().string(containsString("readonly")));

        // a duplicate key, bad JSON and a segment inside a segment all show the form again with a message
        mvc.perform(saveSegment("sg-a", "eddie", "south-asia", "Again", CONDITION, true))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("already exists")));
        mvc.perform(saveSegment("sg-a", "eddie", "broken", "Broken", "{broken", true))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("not valid JSON")))
                .andExpect(content().string(containsString("{broken")));
        mvc.perform(saveSegment("sg-a", "eddie", "nested", "Nested",
                        "{\"type\":\"segment\",\"key\":\"south-asia\"}", true))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("cannot use another segment")));

        // editing replaces it
        mvc.perform(saveSegment("sg-a", "eddie", "south-asia", "South Asia 2", CONDITION, false))
                .andExpect(status().is3xxRedirection());
        assertEquals("South Asia 2", json(api.call(HttpMethod.GET,
                "/api/projects/sg-a/segments/south-asia", null, "alice", null)).get("name").asText());

        // a segment that a flag still uses cannot be deleted
        api.createFlag("sg-a", "seg-flag", "alice", null);
        String withSegment = "{\"killSwitchOn\":false,\"offVariation\":\"off\",\"defaultVariation\":\"off\","
                + "\"userTargets\":{},\"rules\":[{\"id\":\"r1\",\"variation\":\"on\",\"condition\":"
                + "{\"type\":\"segment\",\"key\":\"south-asia\"}}],\"rollout\":null}";
        String developmentUrl = "/api/projects/sg-a/flags/seg-flag/environments/DEVELOPMENT";
        TestApi.expect(200, api.call(HttpMethod.PUT, developmentUrl, withSegment, "alice", null));

        mvc.perform(post("/projects/sg-a/segments/south-asia/delete").with(as("vera")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/projects/sg-a/segments/south-asia/delete").with(as("eddie")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        TestApi.expect(200, api.call(HttpMethod.GET, "/api/projects/sg-a/segments/south-asia", null, "alice", null));

        // once the flag stops using it, it can be deleted
        TestApi.expect(200, api.call(HttpMethod.PUT, developmentUrl, TestApi.envJson(false, "off"), "alice", null));
        mvc.perform(post("/projects/sg-a/segments/south-asia/delete").with(as("eddie")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/sg-a/segments"))
                .andExpect(flash().attributeExists("message"));
        TestApi.expect(404, api.call(HttpMethod.GET, "/api/projects/sg-a/segments/south-asia", null, "alice", null));
    }

    @Test
    void onlyAnAdminCanChangeSettingsAndMembers() throws Exception {
        projectWithTeam("st-a");

        // everybody in the project can look
        mvc.perform(get("/projects/st-a/settings").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("alice")))
                .andExpect(content().string(not(containsString("Save settings"))))
                .andExpect(content().string(not(containsString("Add or change member"))));
        mvc.perform(get("/projects/st-a/settings").with(as("nina"))).andExpect(status().isForbidden());
        mvc.perform(get("/projects/st-a/settings").with(as("alice")))
                .andExpect(content().string(containsString("Save settings")))
                .andExpect(content().string(containsString("Add or change member")));

        // an editor is refused
        mvc.perform(post("/projects/st-a/settings").param("requireApproval", "true").with(as("eddie")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(setMember("st-a", "eddie", "nina", "VIEWER")).andExpect(status().isForbidden());

        // the admin switches approval on and off
        mvc.perform(post("/projects/st-a/settings").param("requireApproval", "true").with(as("alice")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/projects/st-a/settings"))
                .andExpect(flash().attributeExists("message"));
        assertEquals(true, json(api.call(HttpMethod.GET, "/api/projects/st-a/settings", null, "alice", null))
                .get("requireApproval").asBoolean());
        mvc.perform(post("/projects/st-a/settings").with(as("alice")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(false, json(api.call(HttpMethod.GET, "/api/projects/st-a/settings", null, "alice", null))
                .get("requireApproval").asBoolean());

        // add a member, change the role, remove the member
        assertNull(roleOf("st-a", "nina"));
        mvc.perform(setMember("st-a", "alice", "nina", "VIEWER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));
        assertEquals("VIEWER", roleOf("st-a", "nina"));
        mvc.perform(setMember("st-a", "alice", "nina", "APPROVER")).andExpect(status().is3xxRedirection());
        assertEquals("APPROVER", roleOf("st-a", "nina"));
        mvc.perform(post("/projects/st-a/members/nina/remove").with(as("eddie")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/projects/st-a/members/nina/remove").with(as("alice")).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("message"));
        assertNull(roleOf("st-a", "nina"));

        // unknown users and empty names show an error and change nothing
        mvc.perform(setMember("st-a", "alice", "nobody-here", "EDITOR"))
                .andExpect(flash().attributeExists("error"));
        mvc.perform(setMember("st-a", "alice", " ", "EDITOR"))
                .andExpect(flash().attributeExists("error"));
        assertNull(roleOf("st-a", "nobody-here"));

        // the last ADMIN can be neither downgraded nor removed
        mvc.perform(setMember("st-a", "alice", "alice", "EDITOR"))
                .andExpect(flash().attributeExists("error"));
        mvc.perform(post("/projects/st-a/members/alice/remove").with(as("alice")).with(csrf()))
                .andExpect(flash().attributeExists("error"));
        assertEquals("ADMIN", roleOf("st-a", "alice"));
    }

    @Test
    void theProjectPageLinksToTheNewPages() throws Exception {
        projectWithTeam("sg-b");

        mvc.perform(get("/projects/sg-b").with(as("vera")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/projects/sg-b/segments")))
                .andExpect(content().string(containsString("/projects/sg-b/settings")));
    }
}