package com.flagship.server.web;

import com.flagship.core.model.Environment;
import com.flagship.server.api.ChangeRequestResponse;
import com.flagship.server.api.DiffResponse;
import com.flagship.server.api.FlagResponse;
import com.flagship.server.api.ProjectResponse;
import com.flagship.server.api.VersionResponse;
import com.flagship.server.change.ChangeInfo;
import com.flagship.server.change.ConfigDiff;
import com.flagship.server.change.DiffEntry;
import com.flagship.server.entity.ChangeRequestStatus;
import com.flagship.server.entity.Project;
import com.flagship.server.entity.ProjectRole;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.service.ChangeRequestService;
import com.flagship.server.service.FlagService;
import com.flagship.server.service.Outcome;
import com.flagship.server.service.VersionService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin pages, part 2c: version history with diff and restore, and the change requests. */
@Controller
public class ChangeControlPagesController {

    /** One line of the history table. changes = what this version changed compared with the one before it. */
    public record HistoryRow(int version, String author, String reason, Instant createdAt,
                             Integer restoredFrom, boolean initial, boolean current,
                             List<DiffEntry> changes) { }

    private final ProjectRepository projects;
    private final FlagService flags;
    private final VersionService versions;
    private final ChangeRequestService changeRequests;
    private final UiAccess access;

    public ChangeControlPagesController(ProjectRepository projects, FlagService flags,
                                        VersionService versions, ChangeRequestService changeRequests,
                                        UiAccess access) {
        this.projects = projects;
        this.flags = flags;
        this.versions = versions;
        this.changeRequests = changeRequests;
        this.access = access;
    }

    // ---------- version history ----------

    @GetMapping("/projects/{key}/flags/{flagKey}/environments/{env}/history")
    public String history(@PathVariable String key, @PathVariable String flagKey,
                          @PathVariable Environment env,
                          @RequestParam(required = false) Integer from,
                          @RequestParam(required = false) Integer to,
                          Authentication auth, Model model) {
        ProjectRole role = access.require(auth, key, ProjectRole.VIEWER);
        Project project = findProject(key);
        FlagResponse flag = flags.get(key, flagKey);

        List<VersionResponse> all = versions.history(key, flagKey, env);   // newest first
        List<HistoryRow> rows = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            VersionResponse v = all.get(i);
            boolean initial = i == all.size() - 1;
            List<DiffEntry> changes = initial
                    ? List.of()
                    : ConfigDiff.between(all.get(i + 1).config(), v.config());
            rows.add(new HistoryRow(v.version(), v.author(), v.reason(), v.createdAt(), v.restoredFrom(),
                    initial, i == 0, changes));
        }

        DiffResponse compare = null;
        String error = null;
        if (from != null && to != null) {
            try {
                compare = versions.diff(key, flagKey, env, from, to);
            } catch (ResponseStatusException e) {
                error = e.getReason();
            }
        }

        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(project));
        model.addAttribute("flag", flag);
        model.addAttribute("envName", env.name());
        model.addAttribute("rows", rows);
        model.addAttribute("compare", compare);
        model.addAttribute("error", error);
        model.addAttribute("canEdit", role.atLeast(ProjectRole.EDITOR));
        model.addAttribute("requireApproval", project.isRequireApproval());
        return "history";
    }

    /** Puts an old version back in one action. The restore is a new version (or a change request). */
    @PostMapping("/projects/{key}/flags/{flagKey}/environments/{env}/versions/{version}/restore")
    public String restore(@PathVariable String key, @PathVariable String flagKey,
                          @PathVariable Environment env, @PathVariable int version,
                          @RequestParam(defaultValue = "") String reason,
                          Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        try {
            Outcome<VersionResponse> outcome = changeRequests.restore(key, flagKey, env, version,
                    ChangeInfo.of(auth.getName(), reason), null);
            if (outcome.queued() != null) {
                redirect.addFlashAttribute("message", "Change request #" + outcome.queued().id()
                        + " was created to restore version " + version
                        + " and waits for approval by a second person.");
            } else {
                redirect.addFlashAttribute("message", "Version " + version
                        + " was restored as version " + outcome.applied().version() + ".");
            }
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        }
        return "redirect:/projects/" + key + "/flags/" + flagKey + "/environments/" + env + "/history";
    }

    // ---------- change requests ----------

    @GetMapping("/projects/{key}/change-requests")
    public String list(@PathVariable String key,
                       @RequestParam(required = false) ChangeRequestStatus status,
                       Authentication auth, Model model) {
        ProjectRole role = access.require(auth, key, ProjectRole.VIEWER);
        model.addAttribute("username", auth.getName());
        model.addAttribute("project", ProjectResponse.from(findProject(key)));
        model.addAttribute("requests", changeRequests.list(key, status));
        model.addAttribute("status", status);
        model.addAttribute("statuses", ChangeRequestStatus.values());
        model.addAttribute("canEdit", role.atLeast(ProjectRole.EDITOR));
        model.addAttribute("canApprove", role.atLeast(ProjectRole.APPROVER));
        return "change-requests";
    }

    @PostMapping("/projects/{key}/change-requests/{id}/approve")
    public String approve(@PathVariable String key, @PathVariable long id,
                          Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.APPROVER);
        try {
            ChangeRequestResponse r = changeRequests.approve(key, id, auth.getName());
            if (r.status() == ChangeRequestStatus.APPLIED) {
                redirect.addFlashAttribute("message", "Change request #" + id
                        + " was approved and applied as version " + r.appliedVersion() + ".");
            } else {
                redirect.addFlashAttribute("message", "Change request #" + id
                        + " was approved. It will be applied at " + r.applyAt() + " (UTC).");
            }
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error",
                    "Someone else decided this request at the same moment. Reload the page and look again.");
        }
        return "redirect:/projects/" + key + "/change-requests";
    }

    @PostMapping("/projects/{key}/change-requests/{id}/reject")
    public String reject(@PathVariable String key, @PathVariable long id,
                         @RequestParam(defaultValue = "") String note,
                         Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.APPROVER);
        try {
            changeRequests.reject(key, id, auth.getName(), note);
            redirect.addFlashAttribute("message", "Change request #" + id + " was rejected.");
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error",
                    "Someone else decided this request at the same moment. Reload the page and look again.");
        }
        return "redirect:/projects/" + key + "/change-requests";
    }

    @PostMapping("/projects/{key}/change-requests/{id}/cancel")
    public String cancel(@PathVariable String key, @PathVariable long id,
                         Authentication auth, RedirectAttributes redirect) {
        access.require(auth, key, ProjectRole.EDITOR);
        try {
            changeRequests.cancel(key, id, auth.getName());
            redirect.addFlashAttribute("message", "Change request #" + id + " was cancelled.");
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("error", e.getReason());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error",
                    "The request changed at the same moment. Reload the page and look again.");
        }
        return "redirect:/projects/" + key + "/change-requests";
    }

    // ---------- helpers ----------

    private Project findProject(String key) {
        return projects.findByKey(key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + key + "'"));
    }
}