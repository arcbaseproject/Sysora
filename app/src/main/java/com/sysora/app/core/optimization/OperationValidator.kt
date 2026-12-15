package com.sysora.app.core.optimization

import com.sysora.app.core.common.ShellText

/** Last line of defense before anything is written. Pure and side-effect free. */
object OperationValidator {
    /** Never written, whatever the catalog says: security, integrity and hardware-protection interfaces. */
    private val deniedPath = Regex(
        "selinux|enforce|verity|avb|thermal|power_supply|charge|battery|kptr_restrict|dmesg_restrict|" +
            "randomize_va_space|modules_disabled|perf_event_paranoid|yama|panic|sysrq|core_pattern|" +
            "usermodehelper|watchdog|unprivileged|bpf|kexec|lockdown|firmware|regulator|/dev/",
        RegexOption.IGNORE_CASE,
    )
    private val safeValue = Regex("^[A-Za-z0-9_.\\-]{1,64}$")
    private val settingName = Regex("^[a-z0-9_]{1,64}$")

    fun validateTarget(t: Target): String? = when (t) {
        is Target.SysFile -> when {
            !(t.path.startsWith("/proc/sys/") || t.path.startsWith("/sys/")) -> "Only /proc/sys and /sys parameters can be changed."
            ".." in t.path || t.path.any { it.isWhitespace() || it == '\'' } -> "Invalid parameter path."
            deniedPath.containsMatchIn(t.path) -> "This interface protects security or hardware and is read-only in Sysora."
            else -> null
        }
        is Target.GlobalSetting -> if (settingName.matches(t.name)) null else "Invalid setting name."
        Target.PowerSave -> null
        is Target.PackageEnabled -> if (ShellText.isPackageName(t.pkg)) null else "Invalid package name."
        is Target.BackgroundOp -> if (ShellText.isPackageName(t.pkg)) null else "Invalid package name."
        is Target.PackageInstalled -> if (ShellText.isPackageName(t.pkg)) null else "Invalid package name."
        is Target.Permission -> if (ShellText.isPackageName(t.pkg) && ShellText.isPermissionName(t.permission)) null else "Invalid permission."
    }

    /**
     * [constraint] is null only for restore and rollback, where the value was read from the device earlier.
     * Changes without a constraint are otherwise rejected: unknown parameters stay read-only.
     */
    fun validateValue(value: String, constraint: Constraint?, kind: OpKind): String? {
        val v = value.trim()
        if (!safeValue.matches(v)) return "Value contains unsupported characters."
        if (constraint == null) {
            return if (kind == OpKind.RESTORE || kind == OpKind.ROLLBACK) null else "This parameter is not in the validated catalog."
        }
        return when (constraint) {
            is Constraint.Range -> {
                val n = v.toLongOrNull() ?: return "A whole number is required."
                when {
                    n < constraint.min || n > constraint.max -> "Value must be between ${constraint.min} and ${constraint.max}."
                    (n - constraint.min) % constraint.step != 0L -> "Value must be a multiple of ${constraint.step} from ${constraint.min}."
                    else -> null
                }
            }
            is Constraint.Choice -> if (constraint.options.any { sameValue(it, v) }) null else "Value is not supported by this device."
        }
    }
}
