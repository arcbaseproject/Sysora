package com.sysora.app.features

import com.sysora.app.features.diagnostics.BenchmarkRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkConsistencyTest {
    @Test fun flagsRunsWhoseAllCoreScoreCannotBeRight() {
        assertTrue(BenchmarkRunner.consistent(350.0, 1300.0, 4))   // 3.7x on 4 cores: plausible
        assertFalse(BenchmarkRunner.consistent(316.0, 1488.0, 4))  // 4.7x on 4 cores: single stage read low (JIT)
        assertFalse(BenchmarkRunner.consistent(338.0, 298.0, 4))   // all cores slower than one: disturbed
        assertFalse(BenchmarkRunner.consistent(359.0, 2565.0, 4))  // 7.1x on 4 cores: single stage read low
    }

    @Test fun medianIgnoresOneOutlier() {
        assertNull(BenchmarkRunner.median(emptyList()))
        assertEquals(920.0, BenchmarkRunner.median(listOf(1020.0, 920.0, 915.0))!!, 0.0)
        assertEquals(917.5, BenchmarkRunner.median(listOf(920.0, 915.0))!!, 0.0)
    }

    // (score, ok, active changes), newest first
    @Test fun baselineSkipsDisturbedRunsAndStopsAtADifferentChangeCount() {
        val runs = listOf(Triple(1, false, 4), Triple(2, true, 4), Triple(3, true, 4), Triple(4, true, 0), Triple(5, true, 4))
        assertEquals(listOf(2, 3), BenchmarkRunner.baseline(runs, { it.second }, { it.third }).map { it.first })
        val same = (1..5).map { Triple(it, true, 0) }
        assertEquals(listOf(1, 2, 3), BenchmarkRunner.baseline(same, { it.second }, { it.third }).map { it.first })
    }
}
