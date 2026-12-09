package com.flagship.core.eval;

/** The standard strategy: the same buckets as Bucketer, which the evaluator has always used. */
public final class Sha256BucketStrategy implements BucketStrategy {

    @Override
    public int bucket(String flagKey, String userKey) {
        return Bucketer.bucket(flagKey, userKey);
    }
}