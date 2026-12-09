package com.flagship.server.entity;

import com.flagship.core.model.Environment;
import jakarta.persistence.*;
import java.time.Instant;

/** One time an application showed a user a variation of a flag. The user is stored only as a SHA-256 hash. */
@Entity
@Table(name = "usage_exposures", indexes = {
        @Index(name = "idx_exposure_flag", columnList = "project_key, environment, flag_key"),
        @Index(name = "idx_exposure_user", columnList = "user_hash")
})
public class UsageExposure {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_key", nullable = false, length = 100)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Environment environment;

    @Column(name = "flag_key", nullable = false, length = 100)
    private String flagKey;

    @Column(nullable = false, length = 100)
    private String variation;

    @Column(name = "user_hash", nullable = false, length = 64)
    private String userHash;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    public Long getId() { return id; }

    public String getProjectKey() { return projectKey; }
    public void setProjectKey(String projectKey) { this.projectKey = projectKey; }

    public Environment getEnvironment() { return environment; }
    public void setEnvironment(Environment environment) { this.environment = environment; }

    public String getFlagKey() { return flagKey; }
    public void setFlagKey(String flagKey) { this.flagKey = flagKey; }

    public String getVariation() { return variation; }
    public void setVariation(String variation) { this.variation = variation; }

    public String getUserHash() { return userHash; }
    public void setUserHash(String userHash) { this.userHash = userHash; }

    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
}