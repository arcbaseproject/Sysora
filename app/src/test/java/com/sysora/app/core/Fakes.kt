package com.sysora.app.core

import com.sysora.app.core.database.OperationDao
import com.sysora.app.core.database.OperationEntity
import com.sysora.app.core.database.OriginalDao
import com.sysora.app.core.database.OriginalValueEntity
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.optimization.TargetAccess
import com.sysora.app.core.privileges.BackendKind
import com.sysora.app.core.privileges.ExecutionBackend
import com.sysora.app.core.privileges.FileSource
import com.sysora.app.core.privileges.ShellResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Test-only fakes. Production code never sees these. */
class FakeFileSource(private val files: Map<String, String>, private val dirs: Map<String, List<String>> = emptyMap()) : FileSource {
    override suspend fun read(paths: Collection<String>) = paths.associateWith { files[it] }
    override suspend fun list(dir: String) = dirs[dir]
}

class FakeAccess(initial: Map<String, String>) : TargetAccess {
    val values = initial.toMutableMap()
    val writes = mutableListOf<Pair<String, String>>()
    /** Writes to these keys fail outright. */
    val failWrite = mutableSetOf<String>()
    /** Writes to these keys report success but the value does not change (kernel rejected it silently). */
    val ignoreWrite = mutableSetOf<String>()

    override suspend fun read(t: Target) = values[t.key]
    override suspend fun write(t: Target, value: String): ShellResult {
        writes += t.key to value
        if (t.key in failWrite) return ShellResult(1, "", "Permission denied")
        if (t.key !in ignoreWrite) values[t.key] = value
        return ShellResult(0, "", "")
    }
}

object FakeBackend : ExecutionBackend {
    override val kind = BackendKind.ROOT
    override val uid = 0
    override suspend fun exec(command: String, timeoutMs: Long) = ShellResult(0, "", "")
    override suspend fun readFiles(paths: List<String>) = paths.associateWith { null }
    override suspend fun listDir(path: String): List<String>? = null
}

class FakeOriginalDao : OriginalDao {
    val rows = linkedMapOf<String, OriginalValueEntity>()
    private val flow = MutableStateFlow<List<OriginalValueEntity>>(emptyList())
    override fun observe(): Flow<List<OriginalValueEntity>> = flow
    override suspend fun all() = rows.values.toList()
    override suspend fun get(key: String) = rows[key]
    override suspend fun insertIfAbsent(e: OriginalValueEntity) { rows.putIfAbsent(e.key, e); flow.value = rows.values.toList() }
    override suspend fun delete(key: String) { rows.remove(key); flow.value = rows.values.toList() }
}

class FakeOperationDao : OperationDao {
    val rows = mutableListOf<OperationEntity>()
    override fun observe(): Flow<List<OperationEntity>> = MutableStateFlow(rows.reversed())
    override suspend fun batch(batchId: String) = rows.filter { it.batchId == batchId }
    override suspend fun insert(e: OperationEntity) { rows += e.copy(id = rows.size + 1L) }
    override suspend fun activeChangeCount() = 0
    override suspend fun clear() = rows.clear()
}
