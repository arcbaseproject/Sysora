package com.sysora.app.core.privileges

import com.sysora.app.core.common.ShellText
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Root execution through libsu's persistent shell: no process is spawned per command. */
class RootBackend : ExecutionBackend {
    override val kind = BackendKind.ROOT
    override val uid = 0

    override suspend fun exec(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        val r = Shell.cmd(command).exec()
        ShellResult(r.code, r.out.joinToString("\n"), r.err.joinToString("\n"))
    }

    override suspend fun readFiles(paths: List<String>): Map<String, String?> {
        if (paths.isEmpty()) return emptyMap()
        val script = paths.joinToString("\n") { p ->
            val q = ShellText.quote(p)
            "echo '$MARK_BEGIN'$q; cat $q 2>/dev/null; r=\$?; echo; echo \"$MARK_END\$r\""
        }
        return parseBatch(exec(script).out)
    }

    override suspend fun listDir(path: String): List<String>? {
        val r = exec("ls -1a ${ShellText.quote(path)}")
        return if (r.ok) r.out.lines().filter { it.isNotBlank() && it != "." && it != ".." } else null
    }

    companion object {
        const val MARK_BEGIN = "\u0001SYS:"
        const val MARK_END = "\u0001END:"

        /** Parses output of the batched cat script. Exposed for tests. */
        fun parseBatch(out: String): Map<String, String?> {
            val result = LinkedHashMap<String, String?>()
            var current: String? = null
            val buf = StringBuilder()
            for (line in out.lineSequence()) {
                when {
                    line.startsWith(MARK_BEGIN) -> { current = line.removePrefix(MARK_BEGIN); buf.clear() }
                    line.startsWith(MARK_END) && current != null -> {
                        result[current] = if (line.removePrefix(MARK_END) == "0") buf.toString().trim() else null
                        current = null
                    }
                    current != null -> buf.append(line).append('\n')
                }
            }
            return result
        }
    }
}
