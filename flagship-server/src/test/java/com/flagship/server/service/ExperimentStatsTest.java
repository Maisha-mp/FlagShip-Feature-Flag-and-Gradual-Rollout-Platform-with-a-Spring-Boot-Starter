package com.flagship.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ExperimentStatsTest {

    @Test
    void twoProportionTestOnKnownNumbers() {
        // 100 of 1000 convert in control (10%), 150 of 1000 in treatment (15%)
        var c = ExperimentStats.compare("off", 1000, 100, "on", 1000, 150);
        assertEquals(0.05, c.absoluteDifference(), 1e-12);
        assertEquals(3.38, c.zScore(), 0.01);
        assertTrue(c.pValue() > 0.0005 && c.pValue() < 0.0010, "p = " + c.pValue());
    }

    @Test
    void equalRatesShowNoDifference() {
        var c = ExperimentStats.compare("off", 500, 50, "on", 500, 50);
        assertEquals(0.0, c.absoluteDifference(), 1e-12);
        assertEquals(0.0, c.zScore(), 1e-12);
        assertEquals(1.0, c.pValue(), 1e-9);
    }

    @Test
    void noUsersCannotBeTested() {
        var c = ExperimentStats.compare("off", 0, 0, "on", 0, 0);
        assertEquals(0.0, c.zScore(), 1e-12);
        assertEquals(1.0, c.pValue(), 1e-12);
    }

    @Test
    void zeroConversionsCannotBeTested() {
        var c = ExperimentStats.compare("off", 100, 0, "on", 100, 0);
        assertEquals(1.0, c.pValue(), 1e-12);
    }

    @Test
    void erfcMatchesChiSquareCriticalValue() {
        // chi-square 3.84 with 1 degree of freedom is the 5% point
        assertEquals(0.05, ExperimentStats.erfc(Math.sqrt(3.84 / 2)), 0.001);
    }

    @Test
    void evenSplitHasNoMismatch() {
        var check = ExperimentStats.sampleRatio(500, 500, 0.5);
        assertEquals(0.0, check.chiSquare(), 1e-12);
        assertEquals(1.0, check.pValue(), 1e-6);
        assertFalse(check.mismatch());
    }

    @Test
    void lopsidedSplitIsAMismatch() {
        // 600 / 400 observed against an expected 500 / 500: chi-square is 20 + 20 = 40
        var check = ExperimentStats.sampleRatio(600, 400, 0.5);
        assertEquals(40.0, check.chiSquare(), 1e-9);
        assertTrue(check.pValue() < 1e-6);
        assertTrue(check.mismatch());
        assertEquals(0.6, check.observedControlShare(), 1e-12);
    }

    @Test
    void ratioCheckIsSkippedWithoutUsersOrWithAllOrNoneInOneGroup() {
        assertNull(ExperimentStats.sampleRatio(0, 0, 0.5));
        assertNull(ExperimentStats.sampleRatio(10, 10, 1.0));
    }
}