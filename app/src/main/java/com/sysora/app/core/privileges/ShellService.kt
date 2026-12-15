package com.sysora.app.core.privileges

import android.os.Bundle
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Shizuku UserService. Instantiated by Shizuku inside its own process (uid 2000, or 0 when Shizuku runs as root).
 * It only exposes the narrow API in IShellService; callers inside Sysora validate every command first.
 */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String, timeoutMs: Long): Bundle {
        val result = Bundle()
        try {
            val p = ProcessBuilder("sh", "-c", command).start()
            p.outputStream.close()
            var out = ""
            var err = ""
            val outThread = thread { out = p.inputStream.bufferedReader().readText() }
            val errThread = thread { err = p.errorStream.bufferedReader().readText() }
            val finished = p.waitFor(timeoutMs.coerceIn(1_000, 600_000), TimeUnit.MILLISECONDS)
            if (!finished) p.destroyForcibly()
            outThread.join(2_000)
            errThread.join(2_000)
            result.putInt("code", if (finished) p.exitValue() else 124)
            result.putString("out", out)
            result.putString("err", if (finished) err else "$err\nTimed out after ${timeoutMs}ms")
        } catch (e: Exception) {
            result.putInt("code", -1)
            result.putString("err", e.toString())
        }
        return result
    }

    override fun readFiles(paths: Array<String>): Array<String?> =
        Array(paths.size) { i -> runCatching { File(paths[i]).readText() }.getOrNull() }

    override fun listDir(path: String): Array<String>? = File(path).list()
}
