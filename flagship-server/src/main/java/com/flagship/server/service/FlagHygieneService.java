package com.flagship.server.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.core.model.Environment;
import com.flagship.server.api.StaleFlagResponse;
import com.flagship.server.api.StaleReportResponse;
import com.flagship.server.entity.ConfigVersion;
import com.flagship.server.entity.FlagEntity;
import com.flagship.server.entity.Project;
import com.flagship.server.repository.AppUserRepository;
import com.flagship.server.repository.ConfigVersionRepository;
import com.flagship.server.repository.FlagRepository;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.repository.UsageExposureRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** FR9 flag hygiene: who owns a flag, and which flags are stale. */
@Service
public class FlagHygieneService {

    private static final int MAX_OWNER = 100;

    private final ProjectRepository projects;
    private final FlagRepository flags;
    private final ConfigVersionRepository versions;
    private final AppUserRepository users;
    private final UsageExposureRepository exposures;
    private final ObjectMapper mapper;
    private final int unusedDays;
    private final int rolledOutDays;

    public FlagHygieneService(ProjectRepository projects, FlagRepository flags, ConfigVersionRepository versions,
                              AppUserRepository users, UsageExposureRepository exposures, ObjectMapper mapper,
                              @Value("${flagship.stale.unused-days:30}") int unusedDays,
                              @Value("${flagship.stale.rolled-out-days:14}") int rolledOutDays) {
        this.projects = projects;
        this.flags = flags;
        this.versions = versions;
        this.users = users;
        this.exposures = exposures;
        this.mapper = mapper;
        this.unusedDays = unusedDays;
        this.rolledOutDays = rolledOutDays;
    }

    // ---------- owner ----------

    /** The owner's username, or null for a flag that has none. */
    @Transactional(readOnly = true)
    public String ownerOf(String projectKey, String flagKey) {
        return findFlag(findProject(projectKey), flagKey).getOwner();
    }

    @Transactional
    public String setOwner(String projectKey, String flagKey, String owner) {
        FlagEntity flag = findFlag(findProject(projectKey), flagKey);
        String name = owner == null ? "" : owner.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("owner is required (the username of a person)");
        }
        if (name.length() > MAX_OWNER) {
            throw new IllegalArgumentException("owner is longer than " + MAX_OWNER + " characters");
        }
        if (!users.existsByUsername(name)) {
            throw new IllegalArgumentException("Unknown user '" + name + "'");
        }
        flag.setOwner(name);
        flags.save(flag);
        return name;
    }

    // ---------- stale flags ----------

    /** The stale flags of a project as of the given time (a parameter, so tests can look into the future). */
    @Transactional(readOnly = true)
    public StaleReportResponse staleReport(String projectKey, Instant now) {
        Project project = findProject(projectKey);
        Duration unusedFor = Duration.ofDays(unusedDays);
        Duration rolledOutFor = Duration.ofDays(rolledOutDays);
        Map<String, Instant> lastEvaluated = lastEvaluatedByFlag(projectKey);

        List<StaleFlagResponse> stale = new ArrayList<>();
        for (FlagEntity flag : flags.findByProjectOrderByKeyAsc(project)) {
            Instant evaluated = lastEvaluated.get(flag.getKey());
            Instant rolledSince = fullyRolledOutSince(flag);
            List<String> reasons = StaleRules.reasons(flag.getCreatedAt(), evaluated, rolledSince,
                    now, unusedFor, rolledOutFor);
            if (!reasons.isEmpty()) {
                stale.add(new StaleFlagResponse(flag.getKey(), flag.getName(), flag.getOwner(), reasons,
                        flag.getCreatedAt(), evaluated, rolledSince));
            }
        }
        return new StaleReportResponse(unusedDays, rolledOutDays, now, stale);
    }

    /**
     * When each flag was last seen by an application, in any environment, from the usage data.
     * A flag with no exposures is missing from the map, so it counts as unused from its creation.
     */
    private Map<String, Instant> lastEvaluatedByFlag(String projectKey) {
        Map<String, Instant> out = new HashMap<>();
        for (Object[] row : exposures.lastExposureByFlag(projectKey)) {
            out.put((String) row[0], toInstant(row[1]));
        }
        return out;
    }

    /** The database may return the maximum time as any of these types, depending on the driver. */
    private static Instant toInstant(Object value) {
        if (value instanceof Instant i) {
            return i;
        }
        if (value instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        if (value instanceof java.util.Date d) {
            return d.toInstant();
        }
        throw new IllegalStateException("Unexpected time type from the database: " + value);
    }

    /**
     * Since when PRODUCTION has been fully rolled out: the time of the oldest version in the unbroken run of
     * fully rolled out versions that ends with the current one. Null if it is not fully rolled out now,
     * or the flag has no history (then nobody can say since when).
     */
    private Instant fullyRolledOutSince(FlagEntity flag) {
        List<ConfigVersion> history = versions.findByFlagAndEnvironmentOrderByVersionNumberDesc(
                flag, Environment.PRODUCTION);   // newest first
        Instant since = null;
        for (ConfigVersion v : history) {
            if (!StaleRules.fullyRolledOut(tree(v.getConfigJson()))) {
                break;
            }
            since = v.getCreatedAt();
        }
        return since;
    }

    // ---------- helpers ----------

    private Project findProject(String key) {
        return projects.findByKey(key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + key + "'"));
    }

    private FlagEntity findFlag(Project project, String key) {
        return flags.findByProjectAndKey(project, key).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No flag with key '" + key + "'"));
    }

    private JsonNode tree(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored JSON is invalid", e);
        }
    }
}