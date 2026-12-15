package com.sysora.app.core.optimization

import android.system.Os
import android.system.OsConstants
import com.sysora.app.core.hardware.HardwareProfile
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.FileSource
import com.sysora.app.core.privileges.PrivilegeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class KernelParam(val path: String, val name: String, val value: String, val description: String?)

data class KernelFeature(val name: String, val present: Boolean?, val detail: String? = null)

/** Read-side access to kernel information. Writes go through [OptimizationEngine] and only for catalog tunables. */
class KernelRepository(private val fs: FileSource, private val privileges: PrivilegeManager) {

    suspend fun features(hw: HardwareProfile): List<KernelFeature> {
        val probe = listOf(
            "/sys/fs/cgroup/cgroup.controllers", "/sys/kernel/mm/lru_gen/enabled", "/proc/filesystems",
            "/proc/sys/kernel/io_uring_disabled", "/proc/sys/net/core/bpf_jit_enable", "/sys/kernel/mm/transparent_hugepage/enabled",
        )
        val v = fs.read(probe)
        val filesystems = v["/proc/filesystems"]
        fun fsHas(name: String) = filesystems?.lines()?.any { it.trim().endsWith(name) }
        val governors = hw.cpu.policies.flatMap { it.governors }.toSet()
        return listOf(
            KernelFeature("Generic Kernel Image (GKI)", hw.kernel.release.contains("-android"), hw.kernel.release.substringAfter('-', "").substringBefore('-').ifBlank { null }),
            KernelFeature("Pressure stall information (PSI)", hw.hasPsi),
            KernelFeature("ZRAM", hw.zramDevices.isNotEmpty(), hw.zramDevices.joinToString().ifBlank { null }),
            KernelFeature("cgroup v2", v["/sys/fs/cgroup/cgroup.controllers"]?.let { true }, v["/sys/fs/cgroup/cgroup.controllers"]),
            KernelFeature("Multi-gen LRU", v["/sys/kernel/mm/lru_gen/enabled"]?.let { it != "0x0000" }, v["/sys/kernel/mm/lru_gen/enabled"]),
            KernelFeature("Transparent huge pages", v["/sys/kernel/mm/transparent_hugepage/enabled"]?.let { true }, v["/sys/kernel/mm/transparent_hugepage/enabled"]),
            KernelFeature("schedutil governor", if (governors.isEmpty()) null else "schedutil" in governors),
            KernelFeature("BBR congestion control", if (hw.tcpCongestionAvailable.isEmpty()) null else "bbr" in hw.tcpCongestionAvailable),
            KernelFeature("F2FS", fsHas("f2fs")),
            KernelFeature("EROFS", fsHas("erofs")),
            KernelFeature("io_uring", v["/proc/sys/kernel/io_uring_disabled"]?.let { it == "0" }, v["/proc/sys/kernel/io_uring_disabled"]?.let { "io_uring_disabled=$it" }),
            KernelFeature("BPF JIT", v["/proc/sys/net/core/bpf_jit_enable"]?.let { it != "0" }),
            KernelFeature("Page size", true, "${Os.sysconf(OsConstants._SC_PAGESIZE) / 1024} KB"),
        )
    }

    /**
     * Every readable sysctl. Uses one shell read per top-level directory (keeps each binder reply well under 1 MB),
     * or a direct walk of what the app itself may read when no privilege is available.
     */
    suspend fun sysctls(): List<KernelParam> = withContext(Dispatchers.IO) {
        val backend = privileges.backend(Capability.PROTECTED_READ)
        val raw = LinkedHashMap<String, StringBuilder>()
        if (backend != null) {
            val tops = backend.listDir("/proc/sys").orEmpty().filter { Regex("^[a-z0-9_]+$").matches(it) }
            for (t in tops) {
                val r = backend.exec("grep -rs '' /proc/sys/$t", 20_000)
                for (line in r.out.lineSequence()) {
                    val i = line.indexOf(':'); if (i <= 0) continue
                    raw.getOrPut(line.substring(0, i)) { StringBuilder() }.apply { if (isNotEmpty()) append('\n'); append(line.substring(i + 1)) }
                }
            }
        } else {
            File("/proc/sys").walkTopDown().maxDepth(6).filter { it.isFile }.forEach { f ->
                runCatching { f.readText().trim() }.getOrNull()?.let { raw[f.path] = StringBuilder(it) }
            }
        }
        val docs = TunableCatalog.sysctlDescriptions + readOnlyDocs
        raw.map { (path, v) -> KernelParam(path, path.removePrefix("/proc/sys/").replace('/', '.'), v.toString().trim(), docs[path]?.second) }
            .sortedBy { it.name }
    }

    private val readOnlyDocs = mapOf(
        "/proc/sys/kernel/osrelease" to ("" to "Kernel release string."),
        "/proc/sys/kernel/pid_max" to ("" to "Highest process ID before wrap-around."),
        "/proc/sys/kernel/threads-max" to ("" to "System-wide limit on threads."),
        "/proc/sys/kernel/randomize_va_space" to ("" to "Address space layout randomization. Security setting; read-only in Sysora."),
        "/proc/sys/kernel/kptr_restrict" to ("" to "Hides kernel pointers from unprivileged users. Security setting; read-only in Sysora."),
        "/proc/sys/kernel/dmesg_restrict" to ("" to "Restricts kernel log access. Security setting; read-only in Sysora."),
        "/proc/sys/kernel/perf_event_paranoid" to ("" to "Restricts performance counter access. Security setting; read-only in Sysora."),
        "/proc/sys/vm/min_free_kbytes" to ("" to "Memory the kernel keeps free for atomic allocations. Read-only: too low can hang the device."),
        "/proc/sys/vm/overcommit_memory" to ("" to "Memory overcommit policy. Read-only in Sysora."),
        "/proc/sys/vm/extra_free_kbytes" to ("" to "Android-specific extra free memory reserve."),
        "/proc/sys/fs/file-max" to ("" to "System-wide limit on open files."),
        "/proc/sys/fs/file-nr" to ("" to "Allocated, unused and maximum file handles."),
        "/proc/sys/net/ipv4/tcp_available_congestion_control" to ("" to "Congestion control algorithms built into this kernel."),
        "/proc/sys/net/core/somaxconn" to ("" to "Maximum listen backlog for sockets."),
    )
}
