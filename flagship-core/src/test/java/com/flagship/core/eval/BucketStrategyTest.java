package com.flagship.core.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.flagship.core.model.EnvironmentConfig;
import com.flagship.core.model.Rollout;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BucketStrategyTest {

    private final BucketStrategy standard = new Sha256BucketStrategy();

    @Test
    void standardStrategyMatchesTheBucketerExactly() {
        for (int i = 0; i < 10_000; i++) {
            String user = "user-" + i;
            assertEquals(Bucketer.bucket("flag-a", user), standard.bucket("flag-a", user));
            assertEquals(Bucketer.inRollout("flag-a", user, 35.5),
                    standard.inRollout("flag-a", user, 35.5));
        }
    }

    @Test
    void zeroAndHundredPercentAreAllOrNothing() {
        assertFalse(standard.inRollout("flag-a", "user-1", 0));
        assertTrue(standard.inRollout("flag-a", "user-1", 100));
    }

    @Test
    void aReplacementStrategyIsUsedByTheRolloutStep() {
        EnvironmentConfig cfg = new EnvironmentConfig(false, "off", "off", Map.of(), List.of(),
                new Rollout("on", 1));
        EvaluationContext ctx = EvaluationContext.builder("user-1").build();

        // A strategy that puts everybody in bucket 0 is inside a 1 percent rollout.
        RolloutStep everyoneIn = new RolloutStep((flag, user) -> 0);
        assertTrue(everyoneIn.evaluate(cfg, "flag-a", ctx).isPresent());

        // A strategy that puts everybody in bucket 9999 is outside it.
        RolloutStep everyoneOut = new RolloutStep((flag, user) -> 9999);
        assertEquals(Optional.empty(), everyoneOut.evaluate(cfg, "flag-a", ctx));
    }
}