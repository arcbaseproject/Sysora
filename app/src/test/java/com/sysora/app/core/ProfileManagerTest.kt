package com.sysora.app.core

import com.sysora.app.core.database.ProfileDao
import com.sysora.app.core.database.ProfileEntity
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.Profile
import com.sysora.app.core.optimization.ProfileEntry
import com.sysora.app.core.optimization.ProfileManager
import com.sysora.app.core.optimization.Role
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.optimization.Tunable
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class) // keep the real app container out of component tests // real org.json and Build
class ProfileManagerTest {
    private val dao = object : ProfileDao {
        override fun observe() = MutableStateFlow(emptyList<ProfileEntity>())
        override suspend fun get(id: Long): ProfileEntity? = null
        override suspend fun upsert(e: ProfileEntity) = 1L
        override suspend fun delete(id: Long) {}
    }
    private val pm = ProfileManager(dao)
    private val freqs = Constraint.Choice(listOf("300000", "1000000", "2000000", "3000000"))
    private val cpuMax = Tunable(Target.SysFile("/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"), "Max", "", Category.CPU, freqs, role = Role.CPU_MAX)
    private val save = Tunable(Target.PowerSave, "Saver", "", Category.POWER, Constraint.Choice(listOf("0", "1")), role = Role.POWER_SAVE)

    @Test fun builtInsUseDeviceOptions() {
        val p = pm.builtIns(listOf(cpuMax, save), emptyMap()).associateBy { it.id }
        assertEquals("3000000", p.getValue("performance").entries.first { it.key == cpuMax.key }.value)
        assertEquals("2000000", p.getValue("battery").entries.first { it.key == cpuMax.key }.value) // highest ≤ 70% of 3 GHz
        assertEquals("1", p.getValue("battery").entries.first { it.key == save.key }.value)
        assertTrue(p.getValue("balanced").entries.isEmpty())
    }

    @Test fun balancedRestoresOriginalsOfKnownTunablesOnly() {
        val b = pm.builtIns(listOf(cpuMax), mapOf(cpuMax.key to "3000000", "pkg:com.a.b" to "enabled")).first { it.id == "balanced" }
        assertEquals(listOf(ProfileEntry(cpuMax.key, "3000000")), b.entries)
    }

    @Test fun unknownEntriesAreMarkedUnsupported() {
        val profile = Profile("x", "x", "", false, listOf(ProfileEntry(cpuMax.key, "1000000"), ProfileEntry("file:/proc/sys/vm/other", "1")))
        val changes = pm.toChanges(profile, listOf(cpuMax))
        assertNull(changes[0].unsupportedReason)
        assertNotNull(changes[1].unsupportedReason)
    }

    @Test fun exportImportRoundTrip() {
        val p = Profile("custom:1", "Mine", "", false, listOf(ProfileEntry(cpuMax.key, "2000000"), ProfileEntry(save.key, "1")))
        val (name, entries) = pm.parse(pm.export(p))
        assertEquals("Mine", name)
        assertEquals(p.entries, entries)
    }

    @Test fun importRejectsUnsafeContent() {
        fun bad(json: String) = runCatching { pm.parse(json) }.isFailure
        assertTrue(bad("not json"))
        assertTrue(bad("""{"format":"other","version":1,"entries":[]}"""))
        assertTrue(bad("""{"format":"sysora-profile","version":1,"entries":[{"key":"file:/sys/fs/selinux/enforce","value":"0"}]}"""))
        assertTrue(bad("""{"format":"sysora-profile","version":1,"entries":[{"key":"pkg:com.android.systemui","value":"disabled"}]}"""))
        assertTrue(bad("""{"format":"sysora-profile","version":1,"entries":[{"key":"file:/proc/sys/vm/swappiness","value":"1; reboot"}]}"""))
    }
}
