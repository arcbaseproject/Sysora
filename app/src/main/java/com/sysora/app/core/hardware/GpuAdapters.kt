package com.sysora.app.core.hardware

import com.sysora.app.core.privileges.FileSource

/** Each adapter knows one driver family's sysfs layout and returns null when that driver is absent. */
interface GpuAdapter {
    suspend fun detect(fs: FileSource): GpuDevice?
}

private fun familyOf(name: String) = name.lowercase().let {
    when {
        "immortalis" in it -> GpuFamily.IMMORTALIS
        "mali" in it -> GpuFamily.MALI
        "adreno" in it -> GpuFamily.ADRENO
        "powervr" in it || "pvr" in it || "rogue" in it -> GpuFamily.POWERVR
        else -> GpuFamily.GENERIC
    }
}

/** Builds a device from a standard devfreq directory (Hz units). */
private suspend fun fromDevfreq(fs: FileSource, dir: String, name: String, family: GpuFamily, adapter: String, utilPath: String?, utilFormat: UtilFormat): GpuDevice? {
    val files = listOf("cur_freq", "min_freq", "max_freq", "available_frequencies", "governor", "available_governors", "load").map { "$dir/$it" }
    val v = fs.read(files)
    val cur = v["$dir/cur_freq"] ?: return null
    val freqs = Parsing.longs(v["$dir/available_frequencies"]).sorted()
    val loadPath = "$dir/load".takeIf { v[it] != null }
    return GpuDevice(
        name = name, family = family, adapter = adapter,
        curFreqPath = "$dir/cur_freq",
        minFreqPath = "$dir/min_freq".takeIf { v[it] != null },
        maxFreqPath = "$dir/max_freq".takeIf { v[it] != null },
        availableFreqs = freqs,
        governorPath = "$dir/governor".takeIf { v[it] != null },
        availableGovernors = Parsing.words(v["$dir/available_governors"]),
        utilPath = utilPath ?: loadPath,
        utilFormat = if (utilPath != null) utilFormat else UtilFormat.LOAD_AT,
        unitHz = Parsing.gpuUnitHz(freqs.maxOrNull() ?: cur.toLongOrNull()),
    )
}

private suspend fun findDevfreq(fs: FileSource, pattern: Regex): String? =
    fs.list("/sys/class/devfreq")?.firstOrNull { pattern.containsMatchIn(it.lowercase()) }?.let { "/sys/class/devfreq/$it" }

/** Qualcomm Adreno through the KGSL driver. */
object AdrenoAdapter : GpuAdapter {
    private const val BASE = "/sys/class/kgsl/kgsl-3d0"
    override suspend fun detect(fs: FileSource): GpuDevice? {
        val v = fs.read(listOf("$BASE/gpu_model", "$BASE/gpu_busy_percentage", "$BASE/gpubusy", "$BASE/devfreq/cur_freq"))
        if (v.values.all { it == null }) return null
        val name = v["$BASE/gpu_model"]?.takeIf { it.isNotBlank() } ?: "Adreno"
        val (util, fmt) = when {
            v["$BASE/gpu_busy_percentage"] != null -> "$BASE/gpu_busy_percentage" to UtilFormat.PERCENT
            v["$BASE/gpubusy"] != null -> "$BASE/gpubusy" to UtilFormat.BUSY_TOTAL
            else -> null to UtilFormat.PERCENT
        }
        return fromDevfreq(fs, "$BASE/devfreq", name, GpuFamily.ADRENO, "Adreno (KGSL)", util, fmt)
            ?: GpuDevice(name, GpuFamily.ADRENO, "Adreno (KGSL)", null, null, null, emptyList(), null, emptyList(), util, fmt, 1)
    }
}

/** Arm Mali and Immortalis through the kbase driver, including Google Tensor's platform files. */
object MaliAdapter : GpuAdapter {
    override suspend fun detect(fs: FileSource): GpuDevice? {
        val platform = fs.list("/sys/devices/platform")?.firstOrNull { it.lowercase().endsWith(".mali") || it.lowercase() == "mali" }
        val bases = listOfNotNull(platform?.let { "/sys/devices/platform/$it" }, "/sys/class/misc/mali0/device")
        for (base in bases) {
            val files = listOf("gpuinfo", "cur_freq", "available_frequencies", "scaling_min_freq", "scaling_max_freq",
                "utilization", "utilisation", "dvfs_governor", "available_governors", "governor").map { "$base/$it" }
            val v = fs.read(files)
            if (v.values.all { it == null }) continue
            val name = v["$base/gpuinfo"]?.substringBefore(" ")?.takeIf { it.isNotBlank() } ?: "Mali"
            val family = familyOf(name).takeIf { it == GpuFamily.IMMORTALIS } ?: GpuFamily.MALI
            val util = listOf("$base/utilization", "$base/utilisation").firstOrNull { v[it] != null }
            val devfreq = findDevfreq(fs, Regex("mali|g3d|gpu"))
            if (devfreq != null) fromDevfreq(fs, devfreq, name, family, "Mali (kbase + devfreq)", util, UtilFormat.PERCENT)?.let { return it }
            val freqs = Parsing.longs(v["$base/available_frequencies"]).sorted()
            val govPath = listOf("$base/governor", "$base/dvfs_governor").firstOrNull { v[it] != null }
            return GpuDevice(
                name = name, family = family, adapter = "Mali (kbase)",
                curFreqPath = "$base/cur_freq".takeIf { v[it] != null },
                minFreqPath = "$base/scaling_min_freq".takeIf { v[it] != null },
                maxFreqPath = "$base/scaling_max_freq".takeIf { v[it] != null },
                availableFreqs = freqs,
                governorPath = govPath,
                availableGovernors = Parsing.options(v["$base/available_governors"]),
                utilPath = util, utilFormat = UtilFormat.PERCENT,
                unitHz = Parsing.gpuUnitHz(freqs.maxOrNull() ?: v["$base/cur_freq"]?.toLongOrNull()),
            )
        }
        return null
    }
}

/** Imagination PowerVR, usually exposed only as a devfreq node. */
object PowerVrAdapter : GpuAdapter {
    override suspend fun detect(fs: FileSource): GpuDevice? {
        val dir = findDevfreq(fs, Regex("pvr|rgx|powervr|img")) ?: return null
        return fromDevfreq(fs, dir, "PowerVR", GpuFamily.POWERVR, "PowerVR (devfreq)", null, UtilFormat.PERCENT)
    }
}

/** The /sys/kernel/gpu interface used by many Exynos and some Snapdragon kernels. Clocks in MHz. */
object KernelGpuAdapter : GpuAdapter {
    private const val BASE = "/sys/kernel/gpu"
    override suspend fun detect(fs: FileSource): GpuDevice? {
        val names = listOf("gpu_model", "gpu_clock", "gpu_busy", "gpu_freq_table", "gpu_min_clock", "gpu_max_clock", "gpu_governor", "gpu_available_governor")
        val v = fs.read(names.map { "$BASE/$it" })
        if (v["$BASE/gpu_clock"] == null) return null
        val name = v["$BASE/gpu_model"] ?: "GPU"
        val freqs = Parsing.longs(v["$BASE/gpu_freq_table"]).sorted()
        return GpuDevice(
            name = name, family = familyOf(name), adapter = "Kernel GPU interface",
            curFreqPath = "$BASE/gpu_clock",
            minFreqPath = "$BASE/gpu_min_clock".takeIf { v[it] != null },
            maxFreqPath = "$BASE/gpu_max_clock".takeIf { v[it] != null },
            availableFreqs = freqs,
            governorPath = "$BASE/gpu_governor".takeIf { v[it] != null },
            availableGovernors = Parsing.words(v["$BASE/gpu_available_governor"]),
            utilPath = "$BASE/gpu_busy".takeIf { v[it] != null }, utilFormat = UtilFormat.PERCENT,
            unitHz = Parsing.gpuUnitHz(freqs.maxOrNull() ?: v["$BASE/gpu_clock"]?.toLongOrNull()),
        )
    }
}

/** Last resort: any devfreq node that looks like a GPU. */
object GenericDevfreqAdapter : GpuAdapter {
    override suspend fun detect(fs: FileSource): GpuDevice? {
        val dir = findDevfreq(fs, Regex("gpu|g3d|kgsl")) ?: return null
        return fromDevfreq(fs, dir, "GPU", GpuFamily.GENERIC, "Generic devfreq", null, UtilFormat.PERCENT)
    }
}

object GpuUtil {
    /** Parses a utilization reading into 0..100 according to its format. */
    fun parse(raw: String?, format: UtilFormat): Float? {
        if (raw == null) return null
        return when (format) {
            UtilFormat.PERCENT -> Regex("\\d+(\\.\\d+)?").find(raw)?.value?.toFloatOrNull()
            UtilFormat.LOAD_AT -> raw.substringBefore('@').trim().toFloatOrNull()
            UtilFormat.BUSY_TOTAL -> Parsing.longs(raw).let { if (it.size >= 2 && it[1] > 0) it[0] * 100f / it[1] else if (it.size >= 2) 0f else null }
        }?.coerceIn(0f, 100f)
    }

    val adapters: List<GpuAdapter> = listOf(AdrenoAdapter, MaliAdapter, PowerVrAdapter, KernelGpuAdapter, GenericDevfreqAdapter)
}
