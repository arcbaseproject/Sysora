package com.sysora.app.core.common

/** Shell-safety helpers. All values that reach a shell are validated by [OperationValidator] and quoted here. */
object ShellText {
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private val packageRegex = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val permissionRegex = Regex("^[A-Za-z0-9_.]+$")

    fun isPackageName(s: String) = s.length <= 255 && packageRegex.matches(s)
    fun isPermissionName(s: String) = s.length <= 255 && permissionRegex.matches(s)
}
