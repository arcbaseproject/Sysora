package com.sysora.app.core.optimization

import com.sysora.app.core.hardware.HardwareProfile
import com.sysora.app.core.privileges.FileSource

/**
 * The allowlist of writable parameters, generated from detected hardware. A sysctl or sysfs file appears here only if it
 * exists on this device and its valid values are known. Everything else is read-only.
 */
object TunableCatalog {

    private data class Sysctl(val name: String, val title: String, val description: String, val category: Category, val advanced: Boolean, val constraint: (HardwareProfile) -> Constraint?)

    private fun range(min: Long, max: Long, step: Long = 1) = { _: HardwareProfile -> Constraint.Range(min, max, step) }
    private fun choice(vararg pairs: Pair<String, String>) = { _: HardwareProfile -> Constraint.Choice(pairs.map { it.first }, pairs.toMap()) }

    private val sysctls = listOf(
        Sysctl("vm/swappiness", "Swappiness", "Balance between compressing anonymous memory into swap (ZRAM on Android) and dropping file cache. Higher values use ZRAM more readily.", Category.MEMORY, false) { Constraint.Range(0, it.swappinessMax.toLong()) },
        Sysctl("vm/vfs_cache_pressure", "VFS cache pressure", "How aggressively the kernel reclaims directory and inode caches. 100 is the kernel default.", Category.MEMORY, true, range(10, 500, 10)),
        Sysctl("vm/dirty_ratio", "Dirty ratio", "Percent of memory that may hold unwritten data before writers are forced to flush.", Category.MEMORY, true, range(5, 80)),
        Sysctl("vm/dirty_background_ratio", "Dirty background ratio", "Percent of memory holding unwritten data at which background writeback starts. Must not exceed the dirty ratio.", Category.MEMORY, true, range(1, 50)),
        Sysctl("vm/dirty_expire_centisecs", "Dirty expire time", "Age in hundredths of a second after which unwritten data is eligible for writeback.", Category.MEMORY, true, range(100, 6000, 100)),
        Sysctl("vm/dirty_writeback_centisecs", "Writeback interval", "Interval in hundredths of a second between background writeback wake-ups.", Category.MEMORY, true, range(100, 6000, 100)),
        Sysctl("vm/page-cluster", "Swap read-ahead (page-cluster)", "Pages read from swap at once, as a power of two. 0 suits ZRAM, which has no seek cost.", Category.MEMORY, true, range(0, 3)),
        Sysctl("vm/watermark_scale_factor", "Watermark scale factor", "Distance between memory watermarks in 1/10000 of RAM. Higher values wake kswapd earlier.", Category.MEMORY, true, range(10, 1000, 10)),
        Sysctl("net/ipv4/tcp_congestion_control", "TCP congestion control", "Algorithm for new TCP connections. Only algorithms compiled into this kernel are offered. It changes behavior on lossy or congested links; it does not make a connection faster by itself.", Category.NETWORK, false) { hw ->
            hw.tcpCongestionAvailable.takeIf { it.isNotEmpty() }?.let { Constraint.Choice(it) }
        },
        Sysctl("net/ipv4/tcp_fastopen", "TCP Fast Open", "Allows data in the TCP handshake. 1 enables it for outgoing connections, 2 for listening sockets, 3 both.", Category.NETWORK, true, choice("0" to "Off", "1" to "Client", "2" to "Server", "3" to "Client + server")),
        Sysctl("net/ipv4/tcp_slow_start_after_idle", "Slow start after idle", "Resets the congestion window after a connection has been idle.", Category.NETWORK, true, choice("0" to "Off", "1" to "On")),
        Sysctl("net/ipv4/tcp_ecn", "Explicit Congestion Notification", "0 off, 1 request ECN on outgoing connections, 2 accept ECN only when requested.", Category.NETWORK, true, choice("0" to "Off", "1" to "On", "2" to "When requested")),
    )

    val sysctlDescriptions: Map<String, Pair<String, String>> get() = sysctls.associate { "/proc/sys/${it.name}" to (it.title to it.description) }

    private val readAheadOptions = listOf("128", "256", "512", "1024", "2048")
    private val animationOptions = listOf("0", "0.5", "1", "1.5", "2")

    suspend fun build(hw: HardwareProfile, fs: FileSource): List<Tunable> {
        val out = ArrayList<Tunable>()

        for (p in hw.cpu.policies) {
            val group = p.label + (p.coreName?.let { " · $it" } ?: "")
            if (p.governors.isNotEmpty()) out += Tunable(Target.SysFile("${p.path}/scaling_governor"), "Governor", "How the kernel picks clock speeds for these cores.", Category.CPU, Constraint.Choice(p.governors), group, role = Role.CPU_GOVERNOR)
            if (p.availableFreqs.isNotEmpty()) {
                val opts = Constraint.Choice(p.availableFreqs.map { it.toString() })
                out += Tunable(Target.SysFile("${p.path}/scaling_max_freq"), "Maximum frequency", "Upper frequency limit. Lower values reduce heat and power at the cost of peak speed. Vendor power HALs may override this.", Category.CPU, opts, group, role = Role.CPU_MAX, unitHz = 1000, atLeastPath = "${p.path}/scaling_min_freq")
                out += Tunable(Target.SysFile("${p.path}/scaling_min_freq"), "Minimum frequency", "Lower frequency limit. Raising it increases idle power and heat.", Category.CPU, opts, group, role = Role.CPU_MIN, unitHz = 1000, atMostPath = "${p.path}/scaling_max_freq")
            }
        }

        hw.gpu?.let { g ->
            val group = g.name
            if (g.governorPath != null && g.availableGovernors.isNotEmpty())
                out += Tunable(Target.SysFile(g.governorPath), "GPU governor", "GPU frequency scaling policy.", Category.GPU, Constraint.Choice(g.availableGovernors), group, role = Role.GPU_GOVERNOR)
            if (g.availableFreqs.isNotEmpty()) {
                val opts = Constraint.Choice(g.availableFreqs.map { it.toString() })
                if (g.maxFreqPath != null) out += Tunable(Target.SysFile(g.maxFreqPath), "GPU maximum frequency", "Upper GPU clock limit.", Category.GPU, opts, group, role = Role.GPU_MAX, unitHz = g.unitHz, atLeastPath = g.minFreqPath)
                if (g.minFreqPath != null) out += Tunable(Target.SysFile(g.minFreqPath), "GPU minimum frequency", "Lower GPU clock limit. Raising it increases heat and power.", Category.GPU, opts, group, role = Role.GPU_MIN, unitHz = g.unitHz, atMostPath = g.maxFreqPath)
            }
        }

        for (b in hw.blockDevices) {
            if (b.schedulers.size > 1) out += Tunable(Target.SysFile("${b.path}/queue/scheduler"), "I/O scheduler", "Request scheduler for ${b.name}.", Category.STORAGE, Constraint.Choice(b.schedulers), b.name, advanced = true)
            if (b.hasReadAhead) out += Tunable(Target.SysFile("${b.path}/queue/read_ahead_kb"), "Read-ahead", "Kilobytes read ahead on sequential access for ${b.name}.", Category.STORAGE, Constraint.Choice(readAheadOptions, readAheadOptions.associateWith { "$it KB" }), b.name, advanced = true)
        }

        val present = fs.read(sysctls.map { "/proc/sys/${it.name}" })
        for (s in sysctls) {
            val path = "/proc/sys/${s.name}"
            if (present[path] == null) continue
            val c = s.constraint(hw) ?: continue
            out += Tunable(
                Target.SysFile(path), s.title, s.description, s.category, c, s.name.replace('/', '.'), s.advanced,
                atMostPath = if (s.name == "vm/dirty_background_ratio") "/proc/sys/vm/dirty_ratio" else null,
                atLeastPath = if (s.name == "vm/dirty_ratio") "/proc/sys/vm/dirty_background_ratio" else null,
            )
        }

        val anim = Constraint.Choice(animationOptions, animationOptions.associateWith { if (it == "0") "Off" else "${it}×" })
        out += Tunable(Target.GlobalSetting("window_animation_scale"), "Window animation scale", "Android window animation speed multiplier.", Category.POWER, anim, "Animations", role = Role.ANIMATION)
        out += Tunable(Target.GlobalSetting("transition_animation_scale"), "Transition animation scale", "Android activity transition speed multiplier.", Category.POWER, anim, "Animations", role = Role.ANIMATION)
        out += Tunable(Target.GlobalSetting("animator_duration_scale"), "Animator duration scale", "Android animator duration multiplier.", Category.POWER, anim, "Animations", role = Role.ANIMATION)
        out += Tunable(Target.PowerSave, "Battery Saver", "Android's system Battery Saver mode.", Category.POWER, Constraint.Choice(listOf("0", "1"), mapOf("0" to "Off", "1" to "On")), "Power", role = Role.POWER_SAVE)
        out += Tunable(Target.GlobalSetting("adaptive_battery_management_enabled"), "Adaptive Battery", "Android's app-usage-based background restriction.", Category.POWER, Constraint.Choice(listOf("0", "1"), mapOf("0" to "Off", "1" to "On")), "Power")
        return out
    }
}
