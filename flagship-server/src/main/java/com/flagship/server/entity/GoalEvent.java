package com.flagship.server.entity;

import com.flagship.core.model.Environment;
import jakarta.persistence.*;
import java.time.Instant;

/** One time a user reached a goal (for example "purchase"). The user is stored only as a SHA-256 hash. */
@Entity
@Table(name = "goal_events", indexes = {
        @Index(name = "idx_goal_lookup", columnList = "project_key, environment, goal"),
        @Index(name = "idx_goal_user", columnList = "user_hash")
})
public class GoalEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_key", nullable = false, length = 100)
    private String projectKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Environment environment;

    @Column(nullable = false, length = 100)
    private String goal;

    @Column(name = "user_hash", nullable = false, length = 64)
    private String userHash;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    public Long getId() { return id; }

    public String getProjectKey() { return projectKey; }
    public void setProjectKey(String projectKey) { this.projectKey = projectKey; }

    public Environment getEnvironment() { return environment; }
    public void setEnvironment(Environment environment) { this.environment = environment; }

    public String getGoal() { return goal; }
    public void setGoal(String goal) { this.goal = goal; }

    public String getUserHash() { return userHash; }
    public void setUserHash(String userHash) { this.userHash = userHash; }

    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
}