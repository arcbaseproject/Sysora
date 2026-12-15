package com.sysora.app.core

import com.sysora.app.core.optimization.ApplyResult
import com.sysora.app.core.optimization.BackupManager
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.OptimizationEngine
import com.sysora.app.core.optimization.SystemTargetAccess
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.optimization.TargetAccess
import com.sysora.app.core.database.OperationDao
import com.sysora.app.core.database.OperationEntity
import com.sysora.app.core.optimization.Tunable
import com.sysora.app.core.privileges.Capability
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizationEngineTest {
    private val swappiness = Target.SysFile("/proc/sys/vm/swappiness")
    private val vfs = Target.SysFile("/proc/sys/vm/vfs_cache_pressure")
    private val range = Constraint.Range(0, 200)

    private val access = FakeAccess(mapOf(swappiness.key to "100", vfs.key to "100"))
    private val originals = FakeOriginalDao()
    private val ops = FakeOperationDao()
    private var caps = Capability.entries.toSet()
    private var protectedKeys = emptySet<String>()
    private val engine = OptimizationEngine(access, { if (it in caps) FakeBackend else null }, BackupManager(originals) { 1L }, ops, { 2L },
        protection = { if (it.key in protectedKeys) "Protected" else null })

    private fun change(t: Target, v: String) = Change(t, v, t.key, range)

    @Test fun appliesVerifiesBacksUpAndRecords() = runTest {
        val plan = engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"), change(vfs, "50")))
        assertEquals(2, plan.applicable.size)
        val r = engine.apply(plan)
        assertTrue(r is ApplyResult.Success)
        assertEquals("60", access.values[swappiness.key])
        assertEquals("100", originals.rows[swappiness.key]!!.value)
        assertEquals(2, ops.rows.count { it.success })
    }

    @Test fun failedVerificationRollsBackWholeBatch() = runTest {
        access.ignoreWrite += vfs.key
        val r = engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"), change(vfs, "50"))))
        r as ApplyResult.Failure
        assertEquals(1, r.rolledBack)
        assertEquals(0, r.rollbackFailed)
        assertEquals("100", access.values[swappiness.key])
        assertTrue(ops.rows.any { it.kind == OpKind.ROLLBACK.name && it.success })
        // Back at the original value, so no active change remains.
        assertNull(originals.rows[swappiness.key])
    }

    @Test fun writeErrorIsReportedAndRolledBack() = runTest {
        access.failWrite += vfs.key
        val r = engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"), change(vfs, "50"))))
        r as ApplyResult.Failure
        assertTrue(r.message.contains("Permission denied"))
        assertTrue(originals.rows.isEmpty())
        assertEquals(0, r.rollbackFailed)
        assertEquals("100", access.values[swappiness.key])
    }

    @Test fun missingPrivilegeBlocksBeforeAnyWrite() = runTest {
        caps = setOf(Capability.SHELL)
        val plan = engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60")))
        assertTrue(plan.applicable.isEmpty())
        assertTrue(plan.items.single().error!!.contains("Root"))
        engine.apply(plan)
        assertTrue(access.writes.isEmpty())
    }

    @Test fun unsupportedAndInvalidValuesAreRejected() = runTest {
        val missing = Target.SysFile("/proc/sys/vm/does_not_exist")
        val plan = engine.preview(OpKind.CHANGE, "t", listOf(change(missing, "1"), change(swappiness, "999"), Change(vfs, "10", "x", null)))
        assertEquals(3, plan.items.count { it.error != null })
        assertTrue(plan.applicable.isEmpty())
    }

    @Test fun unchangedValuesAreSkipped() = runTest {
        val plan = engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "100")))
        assertTrue(plan.items.single().unchanged)
        val r = engine.apply(plan) as ApplyResult.Success
        assertEquals(1, r.unchanged)
        assertTrue(access.writes.isEmpty())
    }

    @Test fun restoreWritesOriginalsAndClearsBackups() = runTest {
        engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "30"))))
        engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "40"))))
        assertEquals("100", originals.rows[swappiness.key]!!.value) // first original is kept
        val r = engine.apply(engine.restorePlan())
        assertTrue(r is ApplyResult.Success)
        assertEquals("100", access.values[swappiness.key])
        assertTrue(originals.rows.isEmpty())
    }

    @Test fun undoBatchRestoresPreviousValues() = runTest {
        val r = engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "30"), change(vfs, "70")))) as ApplyResult.Success
        engine.apply(engine.undoBatchPlan(r.batchId))
        assertEquals("100", access.values[swappiness.key])
        assertEquals("100", access.values[vfs.key])
    }

    @Test fun protectedPackagesCannotBeChanged() = runTest {
        val pkg = Target.PackageEnabled("com.android.systemui")
        access.values[pkg.key] = "enabled"
        protectedKeys = setOf(pkg.key)
        val plan = engine.preview(OpKind.PACKAGE, "t", listOf(Change(pkg, "disabled", "SystemUI", Constraint.Choice(listOf("enabled", "disabled")))))
        assertEquals("Protected", plan.items.single().error)
        assertTrue(plan.applicable.isEmpty())
    }

    @Test fun protectedPackagesCannotBeUninstalledButRemovedAppsRestore() = runTest {
        val core = Target.PackageInstalled("com.android.systemui")
        access.values[core.key] = "installed"
        protectedKeys = setOf(core.key)
        val choice = Constraint.Choice(listOf("installed", "removed"))
        assertEquals("Protected", engine.preview(OpKind.PACKAGE, "t", listOf(Change(core, "removed", "SystemUI", choice))).items.single().error)

        val bloat = Target.PackageInstalled("com.example.bloat")
        access.values[bloat.key] = "installed"
        val r = engine.apply(engine.preview(OpKind.PACKAGE, "t", listOf(Change(bloat, "removed", "Bloat", choice)))) as ApplyResult.Success
        assertEquals("removed", access.values[bloat.key])
        engine.apply(engine.undoBatchPlan(r.batchId))
        assertEquals("installed", access.values[bloat.key])
    }

    @Test fun pairedMinMaxIsEnforcedAndOrdered() = runTest {
        val max = Target.SysFile("/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq")
        val min = Target.SysFile("/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq")
        access.values[max.key] = "1000"; access.values[min.key] = "300"
        val opts = Constraint.Choice(listOf("300", "1000", "2000"))
        val tMax = Tunable(max, "max", "", Category.CPU, opts, atLeastPath = min.path)
        val tMin = Tunable(min, "min", "", Category.CPU, opts, atMostPath = max.path)
        // min above current max alone is rejected
        assertNotNull(engine.preview(OpKind.CHANGE, "t", listOf(Change(min, "2000", "min", opts, tMin))).items.single().error)
        // raising both together is allowed and the max is written first
        val plan = engine.preview(OpKind.CHANGE, "t", listOf(Change(min, "1000", "min", opts, tMin), Change(max, "2000", "max", opts, tMax)))
        assertEquals(max.key, plan.items.first().change.target.key)
        assertTrue(engine.apply(plan) is ApplyResult.Success)
        assertEquals(listOf(max.key, min.key), access.writes.map { it.first })
    }

    @Test fun actionsWithoutPrivilegeAreRecordedAsFailures() = runTest {
        caps = emptySet()
        val r = engine.runAction("Compile", "compile:com.a.b", Capability.SHELL, "cmd package compile -m speed com.a.b")
        assertTrue(!r.ok)
        assertTrue(ops.rows.single().let { !it.success && it.kind == OpKind.PACKAGE.name })
    }

    @Test fun clampedWriteIsReverted() = runTest {
        val clamping = object : TargetAccess by access {
            override suspend fun write(t: Target, value: String) =
                access.write(t, if (value == "60") "65" else value)
        }
        val e = OptimizationEngine(clamping, { FakeBackend }, BackupManager(originals), ops)
        val result = e.apply(e.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"))))
        assertEquals(1, (result as ApplyResult.Failure).rolledBack)
        assertEquals("100", access.values[swappiness.key])
        assertTrue(originals.rows.isEmpty())
    }

    @Test fun failedRestoreKeepsBothOriginalsForRetry() = runTest {
        engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"), change(vfs, "50"))))
        access.failWrite += vfs.key
        assertTrue(engine.apply(engine.restorePlan()) is ApplyResult.Failure)
        assertEquals("60", access.values[swappiness.key])
        assertEquals("100", originals.rows[swappiness.key]?.value)
        assertEquals("100", originals.rows[vfs.key]?.value)
        access.failWrite.clear()
        assertTrue(engine.apply(engine.restorePlan()) is ApplyResult.Success)
        assertTrue(originals.rows.isEmpty())
    }

    @Test fun historyFailureCannotInterruptRollback() = runTest {
        val broken = object : OperationDao by ops {
            override suspend fun insert(e: OperationEntity) {
                if (ops.rows.isNotEmpty()) error("Database full")
                ops.insert(e)
            }
        }
        val e = OptimizationEngine(access, { FakeBackend }, BackupManager(originals), broken)
        val result = e.apply(e.preview(OpKind.CHANGE, "t", listOf(change(swappiness, "60"), change(vfs, "50"))))
        assertEquals(2, (result as ApplyResult.Failure).rolledBack)
        assertEquals("100", access.values[swappiness.key])
        assertEquals("100", access.values[vfs.key])
        assertTrue(originals.rows.isEmpty())
    }

    @Test fun restoresFrequencyLimitsInSafeOrderWithoutCatalog() = runTest {
        for (pattern in listOf("scaling_%s_freq", "%s_freq", "gpu_%s_clock")) {
            val min = Target.SysFile("/sys/devices/platform/" + pattern.format("min"))
            val max = Target.SysFile("/sys/devices/platform/" + pattern.format("max"))
            for ((first, second) in listOf(min to max, max to min)) {
                val before = if (first == min) "100" else "10"
                val now = if (first == min) "10" else "100"
                access.values[first.key] = before
                access.values[second.key] = before
                engine.apply(engine.preview(OpKind.CHANGE, "t", listOf(change(first, now), change(second, now))))
                val restore = engine.restorePlan()
                assertEquals(second, restore.applicable.first().change.target)
                assertTrue(engine.apply(restore) is ApplyResult.Success)
            }
        }
    }

    @Test fun packageDefaultAndBackgroundCommandsUseCorrectUser() {
        val state = SystemTargetAccess.packageState(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        assertEquals("default", state)
        assertEquals("pm default-state --user 10 'com.example'", SystemTargetAccess.packageCommand("com.example", 10, state!!))
        assertEquals("cmd appops get --user 10 'com.example' RUN_ANY_IN_BACKGROUND",
            SystemTargetAccess.backgroundCommand("com.example", 10))
        assertEquals("cmd appops set --user 10 'com.example' RUN_ANY_IN_BACKGROUND 'ignore'",
            SystemTargetAccess.backgroundCommand("com.example", 10, "ignore"))
    }
}
