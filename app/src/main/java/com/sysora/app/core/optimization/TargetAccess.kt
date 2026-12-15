package com.sysora.app.core.optimization

import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import com.sysora.app.core.common.ShellText.quote
import com.sysora.app.core.hardware.Parsing
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.FileSource
import com.sysora.app.core.privileges.PrivilegeManager
import com.sysora.app.core.privileges.ShellResult
import com.sysora.app.core.privileges.read

/** Reads and writes [Target]s. The engine is the only caller of [write]. */
interface TargetAccess {
    suspend fun read(t: Target): String?
    suspend fun write(t: Target, value: String): ShellResult

    /** Reads many targets; implementations batch file reads into one round trip. */
    suspend fun readAll(targets: List<Target>): Map<String, String?> = targets.associate { it.key to read(it) }
}

class SystemTargetAccess(
    private val context: Context,
    private val privileges: PrivilegeManager,
    private val fs: FileSource,
) : TargetAccess {
    private val pm get() = context.packageManager
    private val userId get() = Process.myUid() / 100_000

    override suspend fun read(t: Target): String? = when (t) {
        is Target.SysFile -> Parsing.selected(fs.read(t.path))
        is Target.GlobalSetting -> Settings.Global.getString(context.contentResolver, t.name) ?: "null"
        Target.PowerSave -> if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) "1" else "0"
        is Target.PackageEnabled -> runCatching {
            packageState(pm.getApplicationEnabledSetting(t.pkg))
        }.getOrNull()
        is Target.PackageInstalled -> runCatching {
            val info = pm.getApplicationInfo(t.pkg, PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()))
            if (info.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED != 0) "installed" else "removed"
        }.getOrNull()
        is Target.Permission -> runCatching {
            val requested = pm.getPackageInfo(t.pkg, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
            if (t.permission !in requested) null
            else if (pm.checkPermission(t.permission, t.pkg) == PackageManager.PERMISSION_GRANTED) "granted" else "revoked"
        }.getOrNull()
        is Target.BackgroundOp -> privileges.backend(Capability.SHELL)?.let { b ->
            val r = b.exec(backgroundCommand(t.pkg, userId))
            if (!r.ok) null else parseAppOp(r.out)
        }
    }

    override suspend fun readAll(targets: List<Target>): Map<String, String?> {
        val files = targets.filterIsInstance<Target.SysFile>()
        val raw = fs.read(files.map { it.path })
        return targets.associate { t -> t.key to if (t is Target.SysFile) Parsing.selected(raw[t.path]) else read(t) }
    }

    override suspend fun write(t: Target, value: String): ShellResult {
        val backend = privileges.require(t.capability)
        val v = value.trim()
        val cmd = when (t) {
            is Target.SysFile -> "echo ${quote(v)} > ${quote(t.path)}"
            is Target.GlobalSetting -> if (v == "null") "settings delete global ${t.name}" else "settings put global ${t.name} ${quote(v)}"
            Target.PowerSave -> "cmd power set-mode ${quote(v)}"
            is Target.PackageEnabled -> packageCommand(t.pkg, userId, v)
            // -k keeps the app's data so a restore brings it back as it was.
            is Target.PackageInstalled -> if (v == "removed") "pm uninstall -k --user $userId ${quote(t.pkg)}" else "cmd package install-existing --user $userId ${quote(t.pkg)}"
            is Target.Permission -> "pm ${if (v == "granted") "grant" else "revoke"} --user $userId ${quote(t.pkg)} ${quote(t.permission)}"
            is Target.BackgroundOp -> backgroundCommand(t.pkg, userId, v)
        }
        return backend.exec(cmd)
    }

    companion object {
        internal fun packageState(state: Int): String? = when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> "default"
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> "enabled"
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> "disabled-explicit"
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER -> "disabled"
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> "disabled-until-used"
            else -> null
        }

        internal fun packageCommand(pkg: String, userId: Int, state: String): String {
            val action = when (state) {
                "default" -> "default-state"
                "enabled" -> "enable"
                "disabled-explicit" -> "disable"
                "disabled" -> "disable-user"
                "disabled-until-used" -> "disable-until-used"
                else -> error("Unknown package state")
            }
            return "pm $action --user $userId ${quote(pkg)}"
        }

        internal fun backgroundCommand(pkg: String, userId: Int, value: String? = null): String {
            val action = if (value == null) "get" else "set"
            val suffix = value?.let { " ${quote(it)}" }.orEmpty()
            return "cmd appops $action --user $userId ${quote(pkg)} RUN_ANY_IN_BACKGROUND$suffix"
        }

        /** "RUN_ANY_IN_BACKGROUND: ignore; time=+1d" -> "ignore"; "No operations." -> "default". */
        fun parseAppOp(out: String): String {
            val line = out.lines().firstOrNull { it.trim().startsWith("RUN_ANY_IN_BACKGROUND") } ?: return "default"
            return line.substringAfter(':').substringBefore(';').trim().ifBlank { "default" }
        }
    }
}
