package com.sysora.app.core.privileges

import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Executes through [ShellService] running in Shizuku's process (shell or root uid). */
class ShizukuBackend(
    private val service: IShellService,
    override val uid: Int,
    private val onDisconnected: () -> Unit,
) : ExecutionBackend {
    override val kind = BackendKind.SHIZUKU

    private inline fun <T> call(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: RemoteException) {
        onDisconnected(); fallback
    } catch (e: RuntimeException) {
        fallback
    }

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        call(ShellResult(-1, "", "Shizuku service disconnected")) {
            val b = service.exec(command, timeoutMs)
            ShellResult(b.getInt("code", -1), b.getString("out").orEmpty(), b.getString("err").orEmpty())
        }
    }

    override suspend fun readFiles(paths: List<String>): Map<String, String?> = withContext(Dispatchers.IO) {
        if (paths.isEmpty()) return@withContext emptyMap()
        call(paths.associateWith { null }) {
            val values = service.readFiles(paths.toTypedArray())
            paths.indices.associate { paths[it] to values.getOrNull(it)?.trim() }
        }
    }

    override suspend fun listDir(path: String): List<String>? = withContext(Dispatchers.IO) {
        call(null) { service.listDir(path)?.toList() }
    }
}
