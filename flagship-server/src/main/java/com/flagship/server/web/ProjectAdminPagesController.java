package com.flagship.server.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.server.api.ProjectResponse;
import com.flagship.server.api.SegmentRequest;
import com.flagship.server.api.SegmentResponse;
import com.flagship.server.entity.Project;
import com.flagship.server.entity.ProjectRole;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.service.MemberService;
import com.flagship.server.service.SegmentService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin pages, part 2b: segments, project settings and members. */
@Controller
public class ProjectAdminPagesController {

    private static final String EXAMPLE_CONDITION =
            "{\"type\":\"condition\",\"attribute\":\"country\",\"operator\":\"IN\",\"values\":[\"BD\",\"IN\"]}";

    /** What the segment form holds (shown again, unchanged, when something is wrong). */
    public record SegmentForm(String key, String name, String condition, boolean creating) { }

    private final ProjectRepository projects;
    private final MemberService members;
    private final SegmentService segments;
    private final UiAccess access;
    private final ObjectMapper mapper;

    public ProjectAdminPagesController(ProjectRepository projects, MemberService members,
                                       SegmentService segments, UiAccess access, ObjectMapper mapper) {
        this.projects = projects;
        this.members = members;
        this.segments = segments;
        this.access = access;
        this.mapper = mapper;
    }

    // ---------- segments ----------

    @GetMapping("/projects/{key}/segments")
    public String segmentList(@PathVariable String key, Authentication auth, Model model) {
        ProjectRole role = access.require(auth, key, ProjectRole.VIEWER);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("segments", segments.list(key));
        model.addAttribute("canEdit", role.atLeast(ProjectRole.EDITOR));
        return "segments";
    }

    @GetMapping("/projects/{key}/segments/new")
    public String newSegment(@PathVariable String key, Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.EDITOR);
        return showSegmentForm(model, auth, key, new SegmentForm("", "", EXAMPLE_CONDITION, true), null);
    }

    @GetMapping("/projects/{key}/segments/{segKey}/edit")
    public String editSegment(@PathVariable String key, @PathVariable String segKey,
                              Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.EDITOR);
        SegmentResponse s = segments.get(key, segKey);
        return showSegmentForm(model, auth, key,
                new SegmentForm(s.key(), s.name(), pretty(s.condition()), false), null);
    }

    /** Creates the segment or replaces it, like PUT on the API. */
    @PostMapping("/projects/{key}/segments")
    public String saveSegment(@PathVariable String key,
                              @RequestParam(defaultValue = "") String segmentKey,
                              @RequestParam(defaultValue = "") String name,
                              @RequestParam(defaultValue = "") String condition,
                              @RequestParam(defaultValue = "true") boolean creating,
                              Authentication auth, Model model, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        findProject(key);
        SegmentForm form = new SegmentForm(segmentKey.trim(), name.trim(), condition, creating);
        try {
            if (form.name().isEmpty() || form.name().length() > 200) {
                throw new IllegalArgumentException("The name is required (at most 200 characters)");
            }
            JsonNode node = parseCondition(condition);
            if (creating && exists(key, form.key())) {
                throw new IllegalArgumentException("A segment with key '" + form.key() + "' already exists");
            }
            segments.put(key, form.key(), new SegmentRequest(form.name(), node));
        } catch (IllegalArgumentException e) {
            return showSegmentForm(model, auth, key, form, e.getMessage());
        } catch (ResponseStatusException e) {
            return showSegmentForm(model, auth, key, form, e.getReason());
        }
        redirect.addFlashAttribute("message", "Segment '" + form.key() + "' was saved. Flags that use it "
                + "see the new condition at once.");
        return "redirect:/projects/" + key + "/segments";
    }

    @PostMapping("/projects/{key}/segments/{segKey}/delete")
    public String deleteSegment(@PathVariable String key, @PathVariable String segKey,
                                Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        try {
            segments.delete(key, segKey);
            redirect.addFlashAttribute("message", "Segment '" + segKey + "' was deleted.");
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        }
        return "redirect:/projects/" + key + "/segments";
    }

    // ---------- settings and members ----------

    @GetMapping("/projects/{key}/settings")
    public String settings(@PathVariable String key, Authentication auth, Model model) {
        ProjectRole role = access.require(auth, key, ProjectRole.VIEWER);
        Project project = findProject(key);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(project));
        model.addAttribute("requireApproval", project.isRequireApproval());
        model.addAttribute("members", members.list(key));
        model.addAttribute("roles", ProjectRole.values());
        model.addAttribute("canAdmin", role.atLeast(ProjectRole.ADMIN));
        return "settings";
    }

    @PostMapping("/projects/{key}/settings")
    public String saveSettings(@PathVariable String key,
                               @RequestParam(defaultValue = "false") boolean requireApproval,
                               Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.ADMIN);
        Project project = findProject(key);
        project.setRequireApproval(requireApproval);
        projects.save(project);
        redirect.addFlashAttribute("message", requireApproval
                ? "Production changes now need approval by a second person."
                : "Production changes no longer need approval.");
        return "redirect:/projects/" + key + "/settings";
    }

    @PostMapping("/projects/{key}/members")
    public String setMember(@PathVariable String key,
                            @RequestParam(defaultValue = "") String username,
                            @RequestParam ProjectRole role,
                            Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.ADMIN);
        String name = username.trim();
        if (name.isEmpty()) {
            redirect.addFlashAttribute("error", "Enter the username of the person to add");
        } else {
            try {
                members.setRole(key, name, role);
                redirect.addFlashAttribute("message", name + " is now " + role + " in this project.");
            } catch (ResponseStatusException e) {
                redirect.addFlashAttribute("error", e.getReason());
            }
        }
        return "redirect:/projects/" + key + "/settings";
    }

    @PostMapping("/projects/{key}/members/{username}/remove")
    public String removeMember(@PathVariable String key, @PathVariable String username,
                               Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.ADMIN);
        try {
            members.remove(key, username);
            redirect.addFlashAttribute("message", username + " was removed from the project.");
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
            return "redirect:/projects/" + key + "/settings";
        }
        // Someone who removed themselves can no longer open this project's pages.
        if (username.equals(auth.getName()) && !access.isSiteAdmin(auth)) {
            return "redirect:/projects";
        }
        return "redirect:/projects/" + key + "/settings";
    }

    // ---------- helpers ----------

    private String showSegmentForm(Model model, Authentication auth, String key, SegmentForm form, String error) {
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("form", form);
        model.addAttribute("error", error);
        return "segment-edit";
    }

    private JsonNode parseCondition(String text) {
        JsonNode node;
        try {
            node = mapper.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The condition is not valid JSON: " + e.getOriginalMessage());
        }
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("The condition must be one JSON object, like { ... }");
        }
        return node;
    }

    private boolean exists(String projectKey, String segmentKey) {
        try {
            segments.get(projectKey, segmentKey);
            return true;
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                return false;
            }
            throw e;
        }
    }

    private String pretty(JsonNode node) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored condition cannot be shown", e);
        }
    }

    private Project findProject(String key) {
        return projects.findByKey(key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + key + "'"));
    }
}