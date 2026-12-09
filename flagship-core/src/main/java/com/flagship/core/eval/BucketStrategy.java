package com.flagship.core.eval;

/** How a user key is placed into a rollout. The standard one is Sha256BucketStrategy. */
public interface BucketStrategy {

    /** Deterministic bucket 0..9999 for this flag and user. */
    int bucket(String flagKey, String userKey);

    /** True if the user falls inside the first percent (0..100) of the rollout. */
    default boolean inRollout(String flagKey, String userKey, double percent) {
        return bucket(flagKey, userKey) < percent * 100.0;
    }
}