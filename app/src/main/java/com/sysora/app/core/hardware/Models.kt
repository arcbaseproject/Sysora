package com.sysora.app.core.hardware

enum class Platform(val label: String) {
    TENSOR("Google Tensor"), SNAPDRAGON("Qualcomm Snapdragon"), MEDIATEK("MediaTek"),
    EXYNOS("Samsung Exynos"), OTHER("Other"),
}

/** One cpufreq policy. On big.LITTLE / DynamIQ SoCs each policy is a cluster. */
data class CpuPolicy(
    val name: String,
    val path: String,
    val cpus: List<Int>,
    val hwMinKHz: Long?,
    val hwMaxKHz: Long?,
    val availableFreqs: List<Long>,
    val governors: List<String>,
    val coreName: String?,
    val capacity: Int?,
) {
    /** "CPU 4" or "CPUs 4–6". */
    val label get() = if (cpus.size == 1) "CPU ${cpus[0]}" else "CPUs ${cpus.first()}–${cpus.last()}"
}

data class CpuInfo(
    val coreCount: Int,
    val arch: String,
    val abis: List<String>,
    val socManufacturer: String,
    val socModel: String,
    val hardware: String,
    val platform: Platform,
    val policies: List<CpuPolicy>,
    val features: List<String>,
)

enum class GpuFamily(val label: String) { ADRENO("Adreno"), MALI("Mali"), IMMORTALIS("Immortalis"), POWERVR("PowerVR"), GENERIC("GPU") }

enum class UtilFormat { PERCENT, BUSY_TOTAL, LOAD_AT }

/** Paths for a detected GPU. Any path may be null when the driver does not expose it. Frequencies are raw driver units. */
data class GpuDevice(
    val name: String,
    val family: GpuFamily,
    val adapter: String,
    val curFreqPath: String?,
    val minFreqPath: String?,
    val maxFreqPath: String?,
    val availableFreqs: List<Long>,
    val governorPath: String?,
    val availableGovernors: List<String>,
    val utilPath: String?,
    val utilFormat: UtilFormat,
    /** Multiply a raw frequency by this to get Hz. */
    val unitHz: Long,
)

data class ThermalZone(val index: Int, val type: String, val tempPath: String)

data class BlockDevice(val name: String, val path: String, val schedulers: List<String>, val hasReadAhead: Boolean, val sizeBytes: Long?)

data class KernelInfo(val release: String, val version: String, val machine: String, val procVersion: String?) {
    /** (major, minor) parsed from the release string, e.g. "6.1.75-android14" -> (6, 1). */
    val majorMinor: Pair<Int, Int>?
        get() = Regex("^(\\d+)\\.(\\d+)").find(release)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
}

data class HardwareProfile(
    val cpu: CpuInfo,
    val gpu: GpuDevice?,
    val thermalZones: List<ThermalZone>,
    val cpuThermal: ThermalZone?,
    val gpuThermal: ThermalZone?,
    val blockDevices: List<BlockDevice>,
    val zramDevices: List<String>,
    val hasPsi: Boolean,
    val kernel: KernelInfo,
    val tcpCongestionAvailable: List<String>,
) {
    /** vm.swappiness accepts up to 200 since Linux 5.8. */
    val swappinessMax: Int
        get() = kernel.majorMinor?.let { (a, b) -> if (a > 5 || (a == 5 && b >= 8)) 200 else 100 } ?: 100
}
