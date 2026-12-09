package com.flagship.server.api;

import com.flagship.core.model.Environment;
import com.flagship.server.service.ExperimentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectKey}")
public class ExperimentController {

    private final ExperimentService service;

    public ExperimentController(ExperimentService service) {
        this.service = service;
    }

    @GetMapping("/flags/{flagKey}/experiment")
    public ExperimentResponse experiment(@PathVariable String projectKey,
                                         @PathVariable String flagKey,
                                         @RequestParam("env") Environment env,
                                         @RequestParam("goal") String goal) {
        return service.experiment(projectKey, flagKey, env, goal);
    }
}