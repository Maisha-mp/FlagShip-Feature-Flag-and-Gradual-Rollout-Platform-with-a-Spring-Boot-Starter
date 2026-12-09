package com.flagship.server.service;

import com.flagship.server.api.ExperimentResponse.Comparison;
import com.flagship.server.api.ExperimentResponse.SampleRatioCheck;

/**
 * Experiment statistics. No database and no Spring, so it can be unit tested with fixed numbers.
 */
public final class ExperimentStats {

    /** A sample ratio mismatch is flagged below this p-value (a strict, common threshold). */
    static final double SRM_THRESHOLD = 0.001;

    private ExperimentStats() { }

    /**
     * Two-proportion z-test, two-sided. The absolute difference is treatment minus control.
     * If either group has no users, or nobody (or everybody) converted, the test cannot run:
     * the result is z = 0 and p = 1.
     */
    public static Comparison compare(String control, long controlUsers, long controlConverted,
                                     String treatment, long treatmentUsers, long treatmentConverted) {
        double diff = rate(treatmentConverted, treatmentUsers) - rate(controlConverted, controlUsers);
        if (controlUsers == 0 || treatmentUsers == 0) {
            return new Comparison(control, treatment, diff, 0.0, 1.0);
        }
        double pooled = (double) (controlConverted + treatmentConverted) / (controlUsers + treatmentUsers);
        double se = Math.sqrt(pooled * (1 - pooled) * (1.0 / controlUsers + 1.0 / treatmentUsers));
        if (se == 0) {
            return new Comparison(control, treatment, diff, 0.0, 1.0);
        }
        double z = diff / se;
        // Two-sided p-value: P(|Z| > |z|) = erfc(|z| / sqrt(2))
        return new Comparison(control, treatment, diff, z, erfc(Math.abs(z) / Math.sqrt(2)));
    }

    /**
     * Chi-square test with 1 degree of freedom: were the users split the way the rollout says?
     * Returns null when there are no users or an expected count is zero, because the test cannot run.
     */
    public static SampleRatioCheck sampleRatio(long controlUsers, long treatmentUsers,
                                               double expectedControlShare) {
        long n = controlUsers + treatmentUsers;
        double expectedControl = n * expectedControlShare;
        double expectedTreatment = n * (1 - expectedControlShare);
        if (n == 0 || expectedControl <= 0 || expectedTreatment <= 0) {
            return null;
        }
        double chi = sq(controlUsers - expectedControl) / expectedControl
                   + sq(treatmentUsers - expectedTreatment) / expectedTreatment;
        // Chi-square with 1 df: P(X > chi) = erfc(sqrt(chi / 2))
        double p = erfc(Math.sqrt(chi / 2));
        return new SampleRatioCheck(expectedControlShare, (double) controlUsers / n, chi, p,
                p < SRM_THRESHOLD);
    }

    static double rate(long converted, long users) {
        return users == 0 ? 0.0 : (double) converted / users;
    }

    private static double sq(double x) {
        return x * x;
    }

    /**
     * Complementary error function (Numerical Recipes erfcc), fractional error below 1.2e-7.
     * The approximation can overshoot slightly, so the result is clamped to [0, 1].
     */
    static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.5 * z);
        double ans = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196
                + t * (0.09678418 + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398
                + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))));
        double result = x >= 0 ? ans : 2.0 - ans;
        return Math.min(1.0, Math.max(0.0, result));
    }
}