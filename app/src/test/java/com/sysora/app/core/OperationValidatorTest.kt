package com.sysora.app.core

import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.OperationValidator
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.privileges.BackendKind
import com.sysora.app.core.privileges.BackendSelector
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.PrivilegeState
import com.sysora.app.core.privileges.RootStatus
import com.sysora.app.core.privileges.ShizukuStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OperationValidatorTest {
    private fun file(p: String) = OperationValidator.validateTarget(Target.SysFile(p))

    @Test fun safetyCriticalPathsAreAlwaysBlocked() {
        listOf(
            "/sys/fs/selinux/enforce", "/proc/sys/kernel/randomize_va_space", "/proc/sys/kernel/kptr_restrict",
            "/sys/class/thermal/thermal_zone0/mode", "/sys/class/power_supply/battery/charge_control_limit",
            "/proc/sys/kernel/panic", "/proc/sys/kernel/core_pattern", "/sys/devices/platform/avb/foo",
            "/proc/sys/kernel/modules_disabled", "/proc/sys/kernel/sysrq",
        ).forEach { assertNotNull(it, file(it)) }
    }

    @Test fun pathsMustBeCleanAndUnderProcSysOrSys() {
        assertNotNull(file("/data/local/tmp/x"))
        assertNotNull(file("/proc/sys/vm/../../../etc/passwd"))
        assertNotNull(file("/proc/sys/vm/swappiness; reboot"))
        assertNotNull(file("/proc/sys/vm/swap'piness"))
        assertNull(file("/proc/sys/vm/swappiness"))
        assertNull(file("/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"))
    }

    @Test fun packageAndPermissionNames() {
        assertNull(OperationValidator.validateTarget(Target.PackageEnabled("com.google.android.youtube")))
        assertNotNull(OperationValidator.validateTarget(Target.PackageEnabled("com.foo; rm -rf /")))
        assertNotNull(OperationValidator.validateTarget(Target.PackageEnabled("nodots")))
        assertNull(OperationValidator.validateTarget(Target.PackageInstalled("com.google.android.youtube")))
        assertNotNull(OperationValidator.validateTarget(Target.PackageInstalled("com.foo && reboot")))
        assertNull(OperationValidator.validateTarget(Target.Permission("com.foo.bar", "android.permission.CAMERA")))
        assertNotNull(OperationValidator.validateTarget(Target.Permission("com.foo.bar", "android.permission.CAMERA && id")))
        assertNotNull(OperationValidator.validateTarget(Target.GlobalSetting("Window Animation")))
    }

    @Test fun rangeValidation() {
        val c = Constraint.Range(0, 200)
        assertNull(OperationValidator.validateValue("60", c, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("201", c, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("-1", c, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("abc", c, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("50 > /etc/x", c, OpKind.CHANGE))
        val stepped = Constraint.Range(100, 6000, 100)
        assertNull(OperationValidator.validateValue("500", stepped, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("550", stepped, OpKind.CHANGE))
    }

    @Test fun choiceValidationComparesNumerically() {
        val c = Constraint.Choice(listOf("0", "0.5", "1"))
        assertNull(OperationValidator.validateValue("1.0", c, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("3", c, OpKind.CHANGE))
        assertNull(OperationValidator.validateValue("schedutil", Constraint.Choice(listOf("schedutil", "performance")), OpKind.CHANGE))
    }

    @Test fun unknownParametersAreReadOnlyExceptForRestore() {
        assertNotNull(OperationValidator.validateValue("10", null, OpKind.CHANGE))
        assertNotNull(OperationValidator.validateValue("10", null, OpKind.PROFILE))
        assertNull(OperationValidator.validateValue("10", null, OpKind.RESTORE))
        assertNull(OperationValidator.validateValue("10", null, OpKind.ROLLBACK))
        assertNotNull(OperationValidator.validateValue("\$(reboot)", null, OpKind.RESTORE))
    }

    @Test fun targetKeysRoundTrip() {
        listOf(Target.SysFile("/proc/sys/vm/swappiness"), Target.GlobalSetting("window_animation_scale"), Target.PowerSave,
            Target.PackageEnabled("com.a.b"), Target.Permission("com.a.b", "android.permission.CAMERA"), Target.BackgroundOp("com.a.b"), Target.PackageInstalled("com.a.b"),
        ).forEach { assertEquals(it, Target.parse(it.key)) }
        assertNull(Target.parse("bogus:thing"))
        assertNull(Target.parse("file:"))
    }

    @Test fun backendSelection() {
        val none = PrivilegeState()
        val shizuku = PrivilegeState(shizuku = ShizukuStatus.READY, shizukuUid = 2000)
        val shizukuRoot = shizuku.copy(shizukuUid = 0)
        val root = PrivilegeState(root = RootStatus.GRANTED)
        Capability.entries.forEach { assertNull(BackendSelector.select(it, none)) }
        assertEquals(BackendKind.SHIZUKU, BackendSelector.select(Capability.SHELL, shizuku))
        assertNull(BackendSelector.select(Capability.KERNEL_WRITE, shizuku))
        assertEquals(BackendKind.SHIZUKU, BackendSelector.select(Capability.KERNEL_WRITE, shizukuRoot))
        assertEquals(BackendKind.ROOT, BackendSelector.select(Capability.KERNEL_WRITE, root))
        assertEquals(BackendKind.ROOT, BackendSelector.select(Capability.SHELL, root))
        assertEquals(BackendKind.ROOT, BackendSelector.select(Capability.KERNEL_WRITE, root.copy(shizuku = ShizukuStatus.READY, shizukuUid = 2000)))
        // Denied or disconnected states grant nothing.
        assertNull(BackendSelector.select(Capability.SHELL, PrivilegeState(shizuku = ShizukuStatus.PERMISSION_DENIED, root = RootStatus.DENIED)))
        assertNull(BackendSelector.select(Capability.SHELL, PrivilegeState(shizuku = ShizukuStatus.DISCONNECTED)))
        assertEquals("Standard", none.modeLabel)
    }
}
