package com.flagship.server.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.core.eval.EvaluationResult;
import com.flagship.core.model.Environment;
import com.flagship.server.api.EvaluationRequest;
import com.flagship.server.api.FlagResponse;
import com.flagship.server.api.ProjectResponse;
import com.flagship.server.entity.Project;
import com.flagship.server.entity.ProjectRole;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.service.EvaluationService;
import com.flagship.server.service.FlagHygieneService;
import com.flagship.server.service.FlagService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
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

/** Admin pages, part 2d: evaluation preview, flag owner and the stale-flag list. */
@Controller
public class HygienePagesController {

    private static final Pattern WHOLE_NUMBER = Pattern.compile("^-?\\d+$");
    private static final Pattern DECIMAL_NUMBER = Pattern.compile("^-?\\d+\\.\\d+$");

    /** What the preview form holds. */
    public record PreviewForm(String env, String userKey, String attributes) { }

    /** One line of the result: a field of the evaluation result and its value. */
    public record FieldRow(String name, String value) { }

    private final ProjectRepository projects;
    private final FlagService flags;
    private final EvaluationService evaluation;
    private final FlagHygieneService hygiene;
    private final UiAccess access;
    private final ObjectMapper mapper;

    public HygienePagesController(ProjectRepository projects, FlagService flags, EvaluationService evaluation,
                                  FlagHygieneService hygiene, UiAccess access, ObjectMapper mapper) {
        this.projects = projects;
        this.flags = flags;
        this.evaluation = evaluation;
        this.hygiene = hygiene;
        this.access = access;
        this.mapper = mapper;
    }

    // ---------- evaluation preview ----------

    @GetMapping("/projects/{key}/flags/{flagKey}/preview")
    public String previewForm(@PathVariable String key, @PathVariable String flagKey,
                              Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.VIEWER);
        return showPreview(model, auth, key, flagKey, new PreviewForm("PRODUCTION", "", ""), null, null);
    }

    /** Evaluates for one user with the same code as the API and the apps. Nothing is changed or recorded. */
    @PostMapping("/projects/{key}/flags/{flagKey}/preview")
    public String preview(@PathVariable String key, @PathVariable String flagKey,
                          @RequestParam(defaultValue = "PRODUCTION") Environment env,
                          @RequestParam(defaultValue = "") String userKey,
                          @RequestParam(defaultValue = "") String attributes,
                          Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.VIEWER);
        PreviewForm form = new PreviewForm(env.name(), userKey.trim(), attributes);
        try {
            if (form.userKey().isEmpty()) {
                throw new IllegalArgumentException("Enter a user key");
            }
            Map<String, Object> parsed = parseAttributes(attributes);
            EvaluationResult result = evaluation.preview(key, flagKey, env,
                    new EvaluationRequest(form.userKey(), parsed));
            return showPreview(model, auth, key, flagKey, form, rowsOf(result), null);
        } catch (IllegalArgumentException e) {
            return showPreview(model, auth, key, flagKey, form, null, e.getMessage());
        } catch (ResponseStatusException e) {
            return showPreview(model, auth, key, flagKey, form, null, e.getReason());
        }
    }

    private String showPreview(Model model, Authentication auth, String key, String flagKey,
                               PreviewForm form, List<FieldRow> rows, String error) {
        FlagResponse flag = flags.get(key, flagKey);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("flag", flag);
        model.addAttribute("envs", Environment.values());
        model.addAttribute("form", form);
        model.addAttribute("rows", rows);
        model.addAttribute("error", error);
        return "preview";
    }

    /** The result as the API shows it: every top-level field with its value. */
    private List<FieldRow> rowsOf(EvaluationResult result) {
        JsonNode tree = mapper.valueToTree(result);
        List<FieldRow> rows = new ArrayList<>();
        tree.fields().forEachRemaining(e -> rows.add(new FieldRow(e.getKey(), text(e.getValue()))));
        return rows;
    }

    private static String text(JsonNode node) {
        if (node.isNull()) {
            return "null";
        }
        return node.isTextual() ? node.asText() : node.toString();
    }

    /**
     * Lines like "country = BD" become attributes. true and false are booleans, plain numbers are numbers,
     * everything else is text. A value in double quotes is always text, e.g. zip = "01234".
     */
    private Map<String, Object> parseAttributes(String text) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Each attribute must look like name = value, got: " + line);
            }
            String name = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            attributes.put(name, attributeValue(value));
        }
        return attributes;
    }

    private static Object attributeValue(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        if (value.equals("true")) {
            return Boolean.TRUE;
        }
        if (value.equals("false")) {
            return Boolean.FALSE;
        }
        if (WHOLE_NUMBER.matcher(value).matches()) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException tooBig) {
                return Double.parseDouble(value);
            }
        }
        if (DECIMAL_NUMBER.matcher(value).matches()) {
            return Double.parseDouble(value);
        }
        return value;
    }

    // ---------- owner ----------

    @PostMapping("/projects/{key}/flags/{flagKey}/owner")
    public String changeOwner(@PathVariable String key, @PathVariable String flagKey,
                              @RequestParam(defaultValue = "") String owner,
                              Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        try {
            String saved = hygiene.setOwner(key, flagKey, owner);
            redirect.addFlashAttribute("message", saved + " is now the owner of '" + flagKey + "'.");
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        }
        return "redirect:/projects/" + key + "/flags/" + flagKey;
    }

    // ---------- stale flags ----------

    @GetMapping("/projects/{key}/stale-flags")
    public String stale(@PathVariable String key, Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.VIEWER);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("report", hygiene.staleReport(key, Instant.now()));
        return "stale-flags";
    }

    // ---------- helpers ----------

    private Project findProject(String key) {
        return projects.findByKey(key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + key + "'"));
    }
}