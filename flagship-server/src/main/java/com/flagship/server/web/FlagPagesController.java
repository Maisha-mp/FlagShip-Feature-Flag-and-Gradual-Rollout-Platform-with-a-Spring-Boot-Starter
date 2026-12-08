package com.flagship.server.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flagship.core.model.Environment;
import com.flagship.core.model.FlagType;
import com.flagship.server.api.ChangeRequestResponse;
import com.flagship.server.api.EnvironmentRequest;
import com.flagship.server.api.EnvironmentResponse;
import com.flagship.server.api.FlagRequest;
import com.flagship.server.api.FlagResponse;
import com.flagship.server.api.ProjectResponse;
import com.flagship.server.change.ChangeInfo;
import com.flagship.server.entity.ChangeRequestStatus;
import com.flagship.server.entity.Project;
import com.flagship.server.entity.ProjectRole;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.service.FlagService;
import com.flagship.server.service.Outcome;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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

/** Admin pages, part 2a: create a flag and edit the full configuration of one environment. */
@Controller
public class FlagPagesController {

    private static final Pattern KEY = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    /** What the new-flag form holds (shown again, unchanged, when something is wrong). */
    public record NewFlagForm(String flagKey, String name, String type, String variations,
                              String defaultVariation, String offVariation, String reason) { }

    /** What the environment form holds. */
    public record EnvForm(boolean killSwitchOn, String offVariation, String defaultVariation,
                          String userTargets, String rules, String rolloutVariation,
                          String rolloutPercent, String reason, String applyAt) { }

    private final ProjectRepository projects;
    private final FlagService flags;
    private final UiAccess access;
    private final ObjectMapper mapper;

    public FlagPagesController(ProjectRepository projects, FlagService flags, UiAccess access,
                               ObjectMapper mapper) {
        this.projects = projects;
        this.flags = flags;
        this.access = access;
        this.mapper = mapper;
    }

    // ---------- create a flag ----------

    @GetMapping("/projects/{key}/new-flag")
    public String newFlagForm(@PathVariable String key, Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.EDITOR);
        NewFlagForm form = new NewFlagForm("", "", "BOOLEAN", "on = true\noff = false", "off", "off", "");
        return showNewFlag(model, auth, key, form, null);
    }

    @PostMapping("/projects/{key}/flags")
    public String createFlag(@PathVariable String key,
                             @RequestParam(defaultValue = "") String flagKey,
                             @RequestParam(defaultValue = "") String name,
                             @RequestParam(defaultValue = "BOOLEAN") String type,
                             @RequestParam(defaultValue = "") String variations,
                             @RequestParam(defaultValue = "") String defaultVariation,
                             @RequestParam(defaultValue = "") String offVariation,
                             @RequestParam(defaultValue = "") String reason,
                             Authentication auth, Model model, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        NewFlagForm form = new NewFlagForm(flagKey.trim(), name.trim(), type, variations,
                defaultVariation.trim(), offVariation.trim(), reason);
        try {
            FlagRequest request = buildFlagRequest(form);
            flags.create(key, request, ChangeInfo.of(auth.getName(), reason));
        } catch (IllegalArgumentException e) {
            return showNewFlag(model, auth, key, form, e.getMessage());
        } catch (ResponseStatusException e) {
            return showNewFlag(model, auth, key, form, e.getReason());
        }
        redirect.addFlashAttribute("message", "Flag '" + form.flagKey()
                + "' was created in all three environments. Edit an environment to add targets, rules or a rollout.");
        return "redirect:/projects/" + key + "/flags/" + form.flagKey();
    }

    // ---------- edit one environment ----------

    @GetMapping("/projects/{key}/flags/{flagKey}/environments/{env}/edit")
    public String editForm(@PathVariable String key, @PathVariable String flagKey,
                           @PathVariable Environment env, Authentication auth, Model model) {
        access.require(auth, key, ProjectRole.EDITOR);
        FlagResponse flag = flags.get(key, flagKey);
        EnvironmentResponse current = environmentOf(flag, env, flagKey);
        return showEdit(model, auth, key, flag, env, formOf(current), null);
    }

    @PostMapping("/projects/{key}/flags/{flagKey}/environments/{env}/edit")
    public String saveEnvironment(@PathVariable String key, @PathVariable String flagKey,
                                  @PathVariable Environment env,
                                  @RequestParam(defaultValue = "false") boolean killSwitchOn,
                                  @RequestParam(defaultValue = "") String offVariation,
                                  @RequestParam(defaultValue = "") String defaultVariation,
                                  @RequestParam(defaultValue = "") String userTargets,
                                  @RequestParam(defaultValue = "") String rules,
                                  @RequestParam(defaultValue = "") String rolloutVariation,
                                  @RequestParam(defaultValue = "") String rolloutPercent,
                                  @RequestParam(defaultValue = "") String reason,
                                  @RequestParam(defaultValue = "") String applyAt,
                                  Authentication auth, Model model, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        FlagResponse flag = flags.get(key, flagKey);
        EnvironmentResponse current = environmentOf(flag, env, flagKey);
        EnvForm form = new EnvForm(killSwitchOn, offVariation.trim(), defaultVariation.trim(), userTargets,
                rules, rolloutVariation.trim(), rolloutPercent.trim(), reason, applyAt.trim());
        try {
            EnvironmentRequest request = buildRequest(form, current);
            Instant at = parseApplyAt(form.applyAt());
            Outcome<FlagResponse> outcome = flags.updateEnvironment(key, flagKey, env, request,
                    ChangeInfo.of(auth.getName(), reason), at);
            redirect.addFlashAttribute("message", messageFor(outcome, env));
        } catch (IllegalArgumentException e) {
            return showEdit(model, auth, key, flag, env, form, e.getMessage());
        } catch (ResponseStatusException e) {
            return showEdit(model, auth, key, flag, env, form, e.getReason());
        }
        return "redirect:/projects/" + key + "/flags/" + flagKey;
    }

    // ---------- showing the pages ----------

    private String showNewFlag(Model model, Authentication auth, String key, NewFlagForm form, String error) {
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("types", FlagType.values());
        model.addAttribute("form", form);
        model.addAttribute("error", error);
        return "new-flag";
    }

    private String showEdit(Model model, Authentication auth, String key, FlagResponse flag,
                            Environment env, EnvForm form, String error) {
        Project project = findProject(key);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(project));
        model.addAttribute("flag", flag);
        model.addAttribute("envName", env.name());
        model.addAttribute("variationNames", flag.variations().keySet());
        model.addAttribute("requireApproval", project.isRequireApproval());
        model.addAttribute("form", form);
        model.addAttribute("error", error);
        return "env-edit";
    }

    private String messageFor(Outcome<FlagResponse> outcome, Environment env) {
        ChangeRequestResponse queued = outcome.queued();
        if (queued == null) {
            return "Saved the " + env + " configuration.";
        }
        if (queued.status() == ChangeRequestStatus.SCHEDULED) {
            return "Change request #" + queued.id() + " is scheduled for " + queued.applyAt() + " (UTC).";
        }
        String text = "Change request #" + queued.id() + " was created and waits for approval by a second person.";
        if (queued.applyAt() != null) {
            text += " After approval it waits until " + queued.applyAt() + " (UTC).";
        }
        return text;
    }

    // ---------- reading the forms ----------

    private FlagRequest buildFlagRequest(NewFlagForm form) {
        if (form.flagKey().isEmpty() || form.flagKey().length() > 100 || !KEY.matcher(form.flagKey()).matches()) {
            throw new IllegalArgumentException(
                    "The key must be lowercase letters, digits and single dashes, e.g. new-checkout");
        }
        if (form.name().isEmpty() || form.name().length() > 200) {
            throw new IllegalArgumentException("The name is required (at most 200 characters)");
        }
        FlagType type;
        try {
            type = FlagType.valueOf(form.type());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown flag type '" + form.type() + "'");
        }
        Map<String, Object> variations = parseVariations(form.variations(), type);
        if (variations.isEmpty()) {
            throw new IllegalArgumentException("Give at least one variation, one per line as name = value");
        }

        Map<Environment, EnvironmentRequest> environments = new EnumMap<>(Environment.class);
        for (Environment env : Environment.values()) {
            environments.put(env, new EnvironmentRequest(false, form.offVariation(), form.defaultVariation(),
                    Map.of(), mapper.createArrayNode(), null));
        }
        return new FlagRequest(form.flagKey(), form.name(), type, variations, environments);
    }

    private Map<String, Object> parseVariations(String text, FlagType type) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Each variation line must look like name = value, got: " + line);
            }
            String name = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("A variation needs a name before the = sign");
            }
            if (result.containsKey(name)) {
                throw new IllegalArgumentException("Variation '" + name + "' is listed twice");
            }
            result.put(name, parseValue(name, value, type));
        }
        return result;
    }

    private Object parseValue(String name, String text, FlagType type) {
        return switch (type) {
            case BOOLEAN -> parseBoolean(name, text);
            case STRING -> unquote(text);
            case NUMBER -> parseNumber(name, text);
            case JSON -> parseJson(name, text);
        };
    }

    private static Object parseBoolean(String name, String text) {
        if (text.equals("true")) {
            return Boolean.TRUE;
        }
        if (text.equals("false")) {
            return Boolean.FALSE;
        }
        throw new IllegalArgumentException(
                "Variation '" + name + "' needs true or false, got '" + text + "'");
    }

    private static String unquote(String text) {
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }

    private static Object parseNumber(String name, String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException notWhole) {
            try {
                double d = Double.parseDouble(text);
                if (Double.isFinite(d)) {
                    return d;
                }
            } catch (NumberFormatException ignored) {
                // falls through to the error below
            }
        }
        throw new IllegalArgumentException("Variation '" + name + "' needs a number, got '" + text + "'");
    }

    private Object parseJson(String name, String text) {
        try {
            Object value = mapper.readValue(text, Object.class);
            if (value instanceof Map || value instanceof java.util.List) {
                return value;
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "Variation '" + name + "' is not valid JSON: " + e.getOriginalMessage());
        }
        throw new IllegalArgumentException("Variation '" + name + "' needs a JSON object or array");
    }

    private EnvironmentRequest buildRequest(EnvForm form, EnvironmentResponse current) {
        Map<String, String> targets = parseUserTargets(form.userTargets());
        JsonNode rules = parseRules(form.rules());
        JsonNode rollout = parseRollout(form, current);
        return new EnvironmentRequest(form.killSwitchOn(), form.offVariation(), form.defaultVariation(),
                targets, rules, rollout);
    }

    private Map<String, String> parseUserTargets(String text) {
        Map<String, String> targets = new LinkedHashMap<>();
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0 || eq == line.length() - 1) {
                throw new IllegalArgumentException("Each user target must look like userKey = variation, got: " + line);
            }
            targets.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        return targets;
    }

    private JsonNode parseRules(String text) {
        if (text.isBlank()) {
            return mapper.createArrayNode();
        }
        try {
            JsonNode node = mapper.readTree(text);
            if (node == null || !node.isArray()) {
                throw new IllegalArgumentException("Rules must be a JSON array like [ ... ] (use [] for no rules)");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Rules are not valid JSON: " + e.getOriginalMessage());
        }
    }

    private JsonNode parseRollout(EnvForm form, EnvironmentResponse current) {
        boolean noVariation = form.rolloutVariation().isEmpty();
        boolean noPercent = form.rolloutPercent().isEmpty();
        if (noVariation && noPercent) {
            return null;
        }
        if (noVariation || noPercent) {
            throw new IllegalArgumentException(
                    "A rollout needs both a variation and a percent (or leave both empty for no rollout)");
        }
        double percent;
        try {
            percent = Double.parseDouble(form.rolloutPercent());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("The rollout percent must be a number, got '" + form.rolloutPercent() + "'");
        }
        if (!(percent >= 0 && percent <= 100)) {
            throw new IllegalArgumentException("The rollout percent must be between 0 and 100");
        }
        // Start from the stored rollout so any other field it has is kept.
        ObjectNode node = current.rollout() != null && current.rollout().isObject()
                ? ((ObjectNode) current.rollout()).deepCopy()
                : mapper.createObjectNode();
        node.put("variation", form.rolloutVariation());
        if (percent == Math.rint(percent)) {
            node.put("percent", (int) percent);
        } else {
            node.put("percent", percent);
        }
        return node;
    }

    /** The optional time from a datetime-local field (like 2026-11-25T10:00), read as UTC. */
    private Instant parseApplyAt(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim()).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("The time must look like 2026-11-25T10:00 (UTC)");
        }
    }

    // ---------- helpers ----------

    private EnvForm formOf(EnvironmentResponse c) {
        String targets = c.userTargets() == null ? "" : c.userTargets().entrySet().stream()
                .map(e -> e.getKey() + " = " + e.getValue())
                .collect(Collectors.joining("\n"));
        boolean hasRollout = c.rollout() != null && !c.rollout().isNull();
        String rolloutVariation = hasRollout ? c.rollout().path("variation").asText() : "";
        String rolloutPercent = hasRollout ? c.rollout().path("percent").asText() : "";
        return new EnvForm(c.killSwitchOn(), c.offVariation(), c.defaultVariation(), targets,
                prettyRules(c.rules()), rolloutVariation, rolloutPercent, "", "");
    }

    private String prettyRules(JsonNode rules) {
        if (rules == null || rules.isNull()) {
            return "[]";
        }
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(rules);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored rules cannot be shown", e);
        }
    }

    private EnvironmentResponse environmentOf(FlagResponse flag, Environment env, String flagKey) {
        EnvironmentResponse c = flag.environments().get(env);
        if (c == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Flag '" + flagKey + "' has no config for " + env);
        }
        return c;
    }

    private Project findProject(String key) {
        return projects.findByKey(key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + key + "'"));
    }
}