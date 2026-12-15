package com.sysora.app.core.privileges

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Read-only access to procfs/sysfs. Implementations batch requests to keep IPC to one round trip. */
interface FileSource {
    suspend fun read(paths: Collection<String>): Map<String, String?>
    suspend fun list(dir: String): List<String>?
}

suspend fun FileSource.read(path: String): String? = read(listOf(path))[path]

/** Reads directly when SELinux allows it, otherwise falls back to the privileged backend if one is authorized. */
class SystemFileSource(private val privileges: PrivilegeManager) : FileSource {
    // Paths the app domain cannot read; skip the direct attempt for these next time.
    private val directDenied = ConcurrentHashMap.newKeySet<String>()

    override suspend fun read(paths: Collection<String>): Map<String, String?> = withContext(Dispatchers.IO) {
        val result = HashMap<String, String?>(paths.size)
        val fallback = ArrayList<String>()
        for (p in paths) {
            if (p in directDenied) { fallback += p; continue }
            val v = try { File(p).readText().trim() } catch (e: Exception) { null }
            if (v != null) result[p] = v else { directDenied += p; fallback += p }
        }
        if (fallback.isNotEmpty()) {
            val backend = privileges.backend(Capability.PROTECTED_READ)
            if (backend != null) result.putAll(backend.readFiles(fallback))
            else fallback.forEach { result[it] = null }
        }
        result
    }

    override suspend fun list(dir: String): List<String>? = withContext(Dispatchers.IO) {
        File(dir).list()?.toList() ?: privileges.backend(Capability.PROTECTED_READ)?.listDir(dir)
    }
}
