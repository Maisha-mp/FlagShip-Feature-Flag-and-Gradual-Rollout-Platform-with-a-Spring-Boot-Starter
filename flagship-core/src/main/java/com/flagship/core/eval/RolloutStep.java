package com.flagship.core.eval;

import com.flagship.core.model.EnvironmentConfig;
import com.flagship.core.model.Rollout;
import java.util.Optional;

final class RolloutStep implements EvaluationStep {

    private final BucketStrategy buckets;

    RolloutStep() {
        this(new Sha256BucketStrategy());
    }

    RolloutStep(BucketStrategy buckets) {
        this.buckets = buckets;
    }

    @Override
    public Optional<Decision> evaluate(EnvironmentConfig cfg, String flagKey, EvaluationContext ctx) {
        Rollout rollout = cfg.rollout();
        if (rollout != null && buckets.inRollout(flagKey, ctx.userKey(), rollout.percent())) {
            return Optional.of(new Decision(rollout.variation(), Reason.ROLLOUT));
        }
        return Optional.empty();
    }
}