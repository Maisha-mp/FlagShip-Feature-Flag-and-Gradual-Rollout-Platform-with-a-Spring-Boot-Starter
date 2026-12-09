package com.flagship.server.api;

import com.flagship.core.model.Environment;
import java.util.List;

/** Result of an A/B test on one flag, one environment and one goal. */
public record ExperimentResponse(
        String flagKey,
        Environment environment,
        String goal,
        List<VariationStats> variations,
        SampleRatioCheck sampleRatio,
        List<Comparison> comparisons,
        String note) {

    /** One variation: how many users saw it, how many of them reached the goal, and the rate. */
    public record VariationStats(String variation, long users, long converted, double conversionRate) { }

    /** Checks whether the users were split the way the rollout said they should be. */
    public record SampleRatioCheck(double expectedControlShare, double observedControlShare,
                                   double chiSquare, double pValue, boolean mismatch) { }

    /** Control against one other variation, with a two-proportion z-test. */
    public record Comparison(String control, String treatment, double absoluteDifference,
                             double zScore, double pValue) { }
}