package com.flagship.starter;

import com.flagship.core.eval.EvaluationContext;

/**
 * The public API an application calls when a user reaches a goal, for example
 * goals.track("purchase", context). Goals are matched to experiments on the server.
 * Never blocks and never throws.
 */
public final class GoalTracker {

    private final UsageRecorder recorder;

    public GoalTracker(UsageRecorder recorder) {
        this.recorder = recorder;
    }

    public void track(String goal, EvaluationContext context) {
        track(goal, context.userKey());
    }

    public void track(String goal, String userKey) {
        try {
            recorder.recordGoal(goal, userKey);
        } catch (RuntimeException ignored) {
            // goal tracking must never break the application
        }
    }
}