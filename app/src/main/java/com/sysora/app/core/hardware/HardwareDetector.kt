package com.sysora.app.core.hardware

import android.os.Build
import android.system.Os
import com.sysora.app.core.privileges.FileSource

/** Device identity that comes from Android rather than sysfs. Injected so detection is testable off-device. */
data class SystemProps(
    val socManufacturer: String,
    val socModel: String,
    val hardware: String,
    val abis: List<String>,
    val unameRelease: String,
    val unameVersion: String,
    val unameMachine: String,
) {
    companion object {
        fun current(): SystemProps {
            val u = runCatching { Os.uname() }.getOrNull()
            return SystemProps(
                Build.SOC_MANUFACTURER, Build.SOC_MODEL, Build.HARDWARE, Build.SUPPORTED_ABIS.toList(),
                u?.release ?: System.getProperty("os.version").orEmpty(), u?.version.orEmpty(), u?.machine ?: System.getProperty("os.arch").orEmpty(),
            )
        }
    }
}

/** Discovers hardware layout at runtime. Nothing about core counts, clusters, governors or frequencies is hardcoded. */
class HardwareDetector(private val fs: FileSource, private val props: () -> SystemProps = SystemProps::current) {

    suspend fun detect(): HardwareProfile {
        val p = props()
        val cpu = detectCpu(p)
        val zones = detectThermal()
        return HardwareProfile(
            cpu = cpu,
            gpu = GpuUtil.adapters.firstNotNullOfOrNull { it.detect(fs) },
            thermalZones = zones,
            cpuThermal = zones.filter { cpuScore(it.type) > 0 }.maxByOrNull { cpuScore(it.type) },
            gpuThermal = zones.firstOrNull { Regex("gpu|g3d|mali|kgsl").containsMatchIn(it.type.lowercase()) },
            blockDevices = detectBlocks(),
            zramDevices = fs.list("/sys/block")?.filter { Regex("^zram\\d+$").matches(it) }?.sorted() ?: emptyList(),
            hasPsi = fs.read(listOf("/proc/pressure/memory"))["/proc/pressure/memory"] != null,
            kernel = KernelInfo(p.unameRelease, p.unameVersion, p.unameMachine, fs.read(listOf("/proc/version"))["/proc/version"]),
            tcpCongestionAvailable = Parsing.words(fs.read(listOf(TCP_AVAILABLE))[TCP_AVAILABLE]),
        )
    }

    private suspend fun detectCpu(p: SystemProps): CpuInfo {
        val base = "/sys/devices/system/cpu"
        val top = fs.read(listOf("$base/possible", "/proc/cpuinfo"))
        val possible = Parsing.cpuList(top["$base/possible"])
        val parts = Parsing.cpuParts(top["/proc/cpuinfo"])
        val policyNames = fs.list("$base/cpufreq")?.filter { Regex("^policy\\d+$").matches(it) }
            ?.sortedBy { it.removePrefix("policy").toInt() } ?: emptyList()
        val files = listOf("related_cpus", "cpuinfo_min_freq", "cpuinfo_max_freq", "scaling_available_frequencies", "scaling_available_governors", "stats/time_in_state")
        val values = fs.read(policyNames.flatMap { n -> files.map { "$base/cpufreq/$n/$it" } })
        val policies = policyNames.map { n ->
            val dir = "$base/cpufreq/$n"
            val cpus = Parsing.cpuList(values["$dir/related_cpus"]).ifEmpty { listOf(n.removePrefix("policy").toInt()) }
            var freqs = Parsing.longs(values["$dir/scaling_available_frequencies"])
            if (freqs.isEmpty()) freqs = values["$dir/stats/time_in_state"]?.lines()?.mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() } ?: emptyList()
            val first = cpus.first()
            CpuPolicy(
                name = n, path = dir, cpus = cpus,
                hwMinKHz = values["$dir/cpuinfo_min_freq"]?.toLongOrNull(),
                hwMaxKHz = values["$dir/cpuinfo_max_freq"]?.toLongOrNull(),
                availableFreqs = freqs.distinct().sorted(),
                governors = Parsing.words(values["$dir/scaling_available_governors"]),
                coreName = parts[first]?.let { Parsing.coreName(it.first, it.second) },
                capacity = null,
            )
        }
        val capacities = fs.read(policies.map { "$base/cpu${it.cpus.first()}/cpu_capacity" })
        return CpuInfo(
            coreCount = possible.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors(),
            arch = p.unameMachine,
            abis = p.abis,
            socManufacturer = p.socManufacturer,
            socModel = p.socModel,
            hardware = p.hardware,
            platform = Parsing.platform(p.socManufacturer, p.socModel, p.hardware),
            policies = policies.map { it.copy(capacity = capacities["$base/cpu${it.cpus.first()}/cpu_capacity"]?.toIntOrNull()) },
            features = Parsing.cpuFeatures(top["/proc/cpuinfo"]),
        )
    }

    private suspend fun detectThermal(): List<ThermalZone> {
        val names = fs.list("/sys/class/thermal")?.filter { Regex("^thermal_zone\\d+$").matches(it) } ?: return emptyList()
        val types = fs.read(names.map { "/sys/class/thermal/$it/type" })
        return names.mapNotNull { n ->
            val type = types["/sys/class/thermal/$n/type"] ?: return@mapNotNull null
            ThermalZone(n.removePrefix("thermal_zone").toInt(), type, "/sys/class/thermal/$n/temp")
        }.sortedBy { it.index }
    }

    private suspend fun detectBlocks(): List<BlockDevice> {
        val names = fs.list("/sys/block")?.filter { Regex("^(sd[a-z]+|mmcblk\\d+|nvme\\d+n\\d+|vd[a-z]+)$").matches(it) }?.sorted() ?: return emptyList()
        val v = fs.read(names.flatMap { listOf("/sys/block/$it/queue/scheduler", "/sys/block/$it/queue/read_ahead_kb", "/sys/block/$it/size") })
        return names.map { n ->
            BlockDevice(
                name = n, path = "/sys/block/$n",
                schedulers = Parsing.options(v["/sys/block/$n/queue/scheduler"]),
                hasReadAhead = v["/sys/block/$n/queue/read_ahead_kb"] != null,
                sizeBytes = v["/sys/block/$n/size"]?.toLongOrNull()?.times(512),
            )
        }
    }

    companion object {
        const val TCP_AVAILABLE = "/proc/sys/net/ipv4/tcp_available_congestion_control"

        /** Higher means more likely to be the CPU package sensor. 0 means not a CPU sensor. */
        fun cpuScore(type: String): Int {
            val t = type.lowercase()
            return when {
                Regex("^cpu(-|_)?(therm|thermal|ss)?$|^cpuss").containsMatchIn(t) -> 5
                t.startsWith("cpu") -> 4
                t in setOf("big", "mid", "little") || t.contains("cluster") -> 3
                t.contains("mtktscpu") || t.contains("soc_thermal") || t == "soc" -> 2
                t.contains("tsens") || t.contains("ap_therm") -> 1
                else -> 0
            }
        }
    }
}
