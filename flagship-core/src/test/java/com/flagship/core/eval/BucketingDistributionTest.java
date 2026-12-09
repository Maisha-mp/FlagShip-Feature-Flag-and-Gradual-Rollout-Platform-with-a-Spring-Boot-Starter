package com.flagship.core.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** QA4: one million user keys through the real bucketer, with a ramp from 10 to 20 percent. */
class BucketingDistributionTest {

    private static final int USERS = 1_000_000;
    private static final String FLAG = "qa4-ramp";

    @Test
    void millionUsersFollowTheRolloutShareAndTheRampKeepsEarlyUsers() {
        int at10 = 0;
        int at20 = 0;
        int droppedWhenRamping = 0;
        for (int i = 0; i < USERS; i++) {
            String user = "user-" + i;
            boolean in10 = Bucketer.inRollout(FLAG, user, 10);
            boolean in20 = Bucketer.inRollout(FLAG, user, 20);
            if (in10) {
                at10++;
            }
            if (in20) {
                at20++;
            }
            if (in10 && !in20) {
                droppedWhenRamping++;
            }
        }
        // Expected 100,000 and 200,000. Standard deviations are about 300 and 400, so 5 sigma is 1,500 and 2,000.
        assertEquals(100_000, at10, 1_500);
        assertEquals(200_000, at20, 2_000);
        // Raising the rollout must never move a user out.
        assertEquals(0, droppedWhenRamping);
    }
}