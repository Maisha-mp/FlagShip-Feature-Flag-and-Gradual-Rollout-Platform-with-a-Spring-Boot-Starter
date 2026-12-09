package com.flagship.server.service;

import com.flagship.core.model.Environment;
import com.flagship.core.model.Rollout;
import com.flagship.server.api.ExperimentResponse;
import com.flagship.server.api.ExperimentResponse.Comparison;
import com.flagship.server.api.ExperimentResponse.SampleRatioCheck;
import com.flagship.server.api.ExperimentResponse.VariationStats;
import com.flagship.server.entity.FlagEntity;
import com.flagship.server.entity.FlagEnvironmentConfig;
import com.flagship.server.entity.Project;
import com.flagship.server.repository.FlagEnvironmentConfigRepository;
import com.flagship.server.repository.FlagRepository;
import com.flagship.server.repository.ProjectRepository;
import com.flagship.server.repository.UsageExposureRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ExperimentService {

    private final ProjectRepository projects;
    private final FlagRepository flags;
    private final FlagEnvironmentConfigRepository configs;
    private final UsageExposureRepository exposures;
    private final FlagConverter converter;

    public ExperimentService(ProjectRepository projects, FlagRepository flags,
                             FlagEnvironmentConfigRepository configs,
                             UsageExposureRepository exposures, FlagConverter converter) {
        this.projects = projects;
        this.flags = flags;
        this.configs = configs;
        this.exposures = exposures;
        this.converter = converter;
    }

    /**
     * The control is the environment's default variation. Each other variation is compared with it.
     * The sample ratio check uses the rollout: its variation should get exactly its percent of users.
     */
    @Transactional(readOnly = true)
    public ExperimentResponse experiment(String projectKey, String flagKey, Environment env, String goal) {
        if (goal == null || goal.isBlank()) {
            throw new IllegalArgumentException("goal must not be empty");
        }
        Project project = projects.findByKey(projectKey).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No project with key '" + projectKey + "'"));
        FlagEntity flag = flags.findByProjectAndKey(project, flagKey).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No flag with key '" + flagKey + "'"));
        FlagEnvironmentConfig cfg = configs.findByFlagAndEnvironment(flag, env).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Flag '" + flagKey + "' has no config for " + env));

        List<String> names = new ArrayList<>(converter.variationsFromJson(flag.getVariationsJson()).keySet());
        Map<String, Long> users = counts(exposures.countUsersByVariation(projectKey, env, flagKey));
        Map<String, Long> converted =
                counts(exposures.countConvertedUsersByVariation(projectKey, env, flagKey, goal));

        List<VariationStats> stats = new ArrayList<>();
        for (String name : names) {
            long n = users.getOrDefault(name, 0L);
            long x = converted.getOrDefault(name, 0L);
            stats.add(new VariationStats(name, n, x, n == 0 ? 0.0 : (double) x / n));
        }

        String control = cfg.getDefaultVariation();
        long controlUsers = users.getOrDefault(control, 0L);
        long totalUsers = users.values().stream().mapToLong(Long::longValue).sum();
        Rollout rollout = converter.rolloutFromJson(cfg.getRolloutJson());

        SampleRatioCheck srm = null;
        String note;
        if (totalUsers == 0) {
            note = "No exposures have been recorded for this flag in this environment yet.";
        } else if (rollout == null) {
            note = "No rollout is set in this environment, so the sample ratio check was skipped.";
        } else if (rollout.variation().equals(control)) {
            note = "The rollout serves the default variation, so there is no split to check.";
        } else {
            srm = ExperimentStats.sampleRatio(controlUsers,
                    users.getOrDefault(rollout.variation(), 0L), 1 - rollout.percent() / 100.0);
            note = srm == null
                    ? "The sample ratio check needs users in both variations and a rollout between 0 and 100 percent."
                    : "Users matched by targets or rules are counted too, so the split can differ from the rollout.";
        }

        List<Comparison> comparisons = new ArrayList<>();
        long controlConverted = converted.getOrDefault(control, 0L);
        for (VariationStats s : stats) {
            if (!s.variation().equals(control)) {
                comparisons.add(ExperimentStats.compare(control, controlUsers, controlConverted,
                        s.variation(), s.users(), s.converted()));
            }
        }
        return new ExperimentResponse(flagKey, env, goal, stats, srm, comparisons, note);
    }

    private static Map<String, Long> counts(List<Object[]> rows) {
        Map<String, Long> out = new HashMap<>();
        for (Object[] row : rows) {
            out.put((String) row[0], ((Number) row[1]).longValue());
        }
        return out;
    }
}