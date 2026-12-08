package com.flagship.server.api;

import com.flagship.server.service.FlagHygieneService;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Flag hygiene: the stale-flag list and the owner of a flag. */
@RestController
@RequestMapping("/api/projects/{projectKey}")
public class HygieneController {

    public record OwnerRequest(String owner) { }

    public record OwnerResponse(String owner) { }

    private final FlagHygieneService service;

    public HygieneController(FlagHygieneService service) {
        this.service = service;
    }

    @GetMapping("/stale-flags")
    public StaleReportResponse stale(@PathVariable String projectKey) {
        return service.staleReport(projectKey, Instant.now());
    }

    @GetMapping("/flags/{flagKey}/owner")
    public OwnerResponse owner(@PathVariable String projectKey, @PathVariable String flagKey) {
        return new OwnerResponse(service.ownerOf(projectKey, flagKey));
    }

    @PutMapping("/flags/{flagKey}/owner")
    public OwnerResponse setOwner(@PathVariable String projectKey, @PathVariable String flagKey,
                                  @RequestBody OwnerRequest request) {
        return new OwnerResponse(service.setOwner(projectKey, flagKey, request.owner()));
    }
}