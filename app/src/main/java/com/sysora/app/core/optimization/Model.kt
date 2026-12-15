package com.sysora.app.core.optimization

import com.sysora.app.core.common.Format
import com.sysora.app.core.privileges.Capability

/** Something Sysora can read and, with the right privilege, change. The key is stable and stored in backups. */
sealed interface Target {
    val key: String
    val capability: Capability

    data class SysFile(val path: String) : Target {
        override val key get() = "file:$path"
        override val capability get() = Capability.KERNEL_WRITE
    }
    data class GlobalSetting(val name: String) : Target {
        override val key get() = "global:$name"
        override val capability get() = Capability.SHELL
    }
    data object PowerSave : Target {
        override val key = "power:savemode"
        override val capability = Capability.SHELL
    }
    data class PackageEnabled(val pkg: String) : Target {
        override val key get() = "pkg:$pkg"
        override val capability get() = Capability.SHELL
    }
    /** Installed for the current user. "removed" keeps the APK on the system image, so install-existing restores it. */
    data class PackageInstalled(val pkg: String) : Target {
        override val key get() = "installed:$pkg"
        override val capability get() = Capability.SHELL
    }
    data class Permission(val pkg: String, val permission: String) : Target {
        override val key get() = "perm:$pkg:$permission"
        override val capability get() = Capability.SHELL
    }
    data class BackgroundOp(val pkg: String) : Target {
        override val key get() = "bg:$pkg"
        override val capability get() = Capability.SHELL
    }

    companion object {
        fun parse(key: String): Target? {
            val kind = key.substringBefore(':'); val rest = key.substringAfter(':', "")
            if (rest.isEmpty()) return null
            return when (kind) {
                "file" -> SysFile(rest)
                "global" -> GlobalSetting(rest)
                "power" -> if (rest == "savemode") PowerSave else null
                "pkg" -> PackageEnabled(rest)
                "installed" -> PackageInstalled(rest)
                "perm" -> rest.split(':').takeIf { it.size == 2 }?.let { Permission(it[0], it[1]) }
                "bg" -> BackgroundOp(rest)
                else -> null
            }
        }
    }
}

sealed interface Constraint {
    data class Range(val min: Long, val max: Long, val step: Long = 1) : Constraint
    data class Choice(val options: List<String>, val labels: Map<String, String> = emptyMap()) : Constraint
}

enum class Category(val label: String) { CPU("CPU"), GPU("GPU"), MEMORY("Memory"), STORAGE("Storage I/O"), NETWORK("Network"), POWER("Android settings") }

enum class Role { CPU_MIN, CPU_MAX, CPU_GOVERNOR, GPU_MIN, GPU_MAX, GPU_GOVERNOR, ANIMATION, POWER_SAVE }

/** A validated, device-specific writable parameter. Only tunables built by [TunableCatalog] can be changed. */
data class Tunable(
    val target: Target,
    val title: String,
    val description: String,
    val category: Category,
    val constraint: Constraint,
    val group: String? = null,
    val advanced: Boolean = false,
    val role: Role? = null,
    /** When set, the raw value is a frequency and this converts it to Hz. */
    val unitHz: Long? = null,
    /** Paths of sibling parameters this value must stay at or below / at or above. */
    val atMostPath: String? = null,
    val atLeastPath: String? = null,
) {
    val key get() = target.key

    fun display(value: String?): String {
        if (value == null) return Format.NA
        if (value == "null") return "Default (unset)"
        (constraint as? Constraint.Choice)?.labels?.get(value)?.let { return it }
        unitHz?.let { u -> value.toLongOrNull()?.let { return Format.hz(it * u) } }
        return value
    }
}

data class Change(
    val target: Target,
    val value: String,
    val label: String,
    val constraint: Constraint?,
    val tunable: Tunable? = null,
    /** Set by the caller when it already knows the change cannot apply on this device. */
    val unsupportedReason: String? = null,
)

enum class OpKind { CHANGE, PROFILE, RESTORE, ROLLBACK, PACKAGE }

data class PlanItem(val change: Change, val current: String?, val error: String?) {
    val unchanged get() = error == null && current != null && sameValue(current, change.value)
}

data class Plan(val kind: OpKind, val title: String, val items: List<PlanItem>) {
    val applicable get() = items.filter { it.error == null && !it.unchanged }
}

sealed interface ApplyResult {
    data class Success(val batchId: String, val applied: Int, val unchanged: Int) : ApplyResult
    data class Failure(val message: String, val applied: Int, val rolledBack: Int, val rollbackFailed: Int) : ApplyResult
}

/** Values compare numerically when both are numbers ("1" == "1.0"), otherwise as trimmed strings. */
fun sameValue(a: String, b: String): Boolean {
    val x = a.trim(); val y = b.trim()
    val dx = x.toDoubleOrNull(); val dy = y.toDoubleOrNull()
    return if (dx != null && dy != null) kotlin.math.abs(dx - dy) < 1e-6 else x == y
}
