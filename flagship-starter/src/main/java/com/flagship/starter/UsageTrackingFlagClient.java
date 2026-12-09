package com.flagship.starter;

import com.flagship.core.eval.EvaluationContext;
import com.flagship.core.eval.EvaluationResult;
import java.util.Optional;

/**
 * Decorator: wraps the application's FlagClient and records one exposure for every
 * evaluation that returns a variation. It sits outside the cache, so cache hits are
 * recorded too. Recording never blocks and never throws, so evaluation is never affected.
 */
public final class UsageTrackingFlagClient implements FlagClient {

    private final FlagClient delegate;
    private final UsageRecorder recorder;

    public UsageTrackingFlagClient(FlagClient delegate, UsageRecorder recorder) {
        this.delegate = delegate;
        this.recorder = recorder;
    }

    /** The client this one wraps (the Actuator endpoint uses it to find the cache). */
    public FlagClient delegate() {
        return delegate;
    }

    @Override
    public Optional<EvaluationResult> evaluate(String flagKey, EvaluationContext context) {
        Optional<EvaluationResult> result = delegate.evaluate(flagKey, context);
        if (result.isPresent()) {
            try {
                recorder.recordExposure(flagKey, result.get().variationName(), context.userKey());
            } catch (RuntimeException ignored) {
                // usage reporting must never break flag evaluation
            }
        }
        return result;
    }
}