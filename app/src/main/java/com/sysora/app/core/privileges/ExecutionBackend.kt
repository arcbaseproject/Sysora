package com.sysora.app.core.privileges

enum class BackendKind { ROOT, SHIZUKU }

data class ShellResult(val code: Int, val out: String, val err: String) {
    val ok get() = code == 0
    val message get() = err.ifBlank { out }.trim().ifBlank { "exit code $code" }
}

/** A privileged execution channel. Never exposed to the UI: only the optimization engine, monitors and repositories call it. */
interface ExecutionBackend {
    val kind: BackendKind
    /** 0 for root, 2000 for the ADB shell user. */
    val uid: Int
    suspend fun exec(command: String, timeoutMs: Long = 15_000): ShellResult
    /** Reads several files in one round trip. Missing or unreadable files map to null. */
    suspend fun readFiles(paths: List<String>): Map<String, String?>
    suspend fun listDir(path: String): List<String>?
}

enum class Capability(val description: String) {
    PROTECTED_READ("read protected system files"),
    SHELL("run shell-level package and settings operations"),
    KERNEL_WRITE("modify kernel parameters"),
}

class PrivilegeException(message: String) : Exception(message)
