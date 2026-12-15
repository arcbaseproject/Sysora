package com.sysora.app.features

import com.sysora.app.features.diagnostics.BenchmarkRunner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkConsistencyTest {
    @Test fun flagsRunsWhoseAllCoreScoreCannotBeRight() {
        assertTrue(BenchmarkRunner.consistent(350.0, 1300.0, 4))   // 3.7x on 4 cores: plausible
        assertFalse(BenchmarkRunner.consistent(316.0, 1488.0, 4))  // 4.7x on 4 cores: single stage read low (JIT)
        assertFalse(BenchmarkRunner.consistent(338.0, 298.0, 4))   // all cores slower than one: disturbed
        assertFalse(BenchmarkRunner.consistent(359.0, 2565.0, 4))  // 7.1x on 4 cores: single stage read low
    }
}
