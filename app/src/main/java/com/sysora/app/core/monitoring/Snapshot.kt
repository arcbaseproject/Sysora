package com.sysora.app.core.monitoring

/** One sampling tick. Nullable fields are genuinely unavailable on this device or privilege level; never filled with guesses. */
data class SystemSnapshot(
    val timestamp: Long,
    val cpuUsage: Float?,
    val coreUsage: List<Float?>,
    val coreFreqKHz: List<Long?>,
    val gpuUtil: Float?,
    val gpuFreqHz: Long?,
    val memory: MemorySnapshot?,
    val zram: ZramSnapshot?,
    val psi: PsiSnapshot?,
    val battery: BatterySnapshot?,
    val storage: StorageSnapshot?,
    val diskReadBps: Long?,
    val diskWriteBps: Long?,
    val netRxBps: Long?,
    val netTxBps: Long?,
    val netRxTotal: Long?,
    val netTxTotal: Long?,
    val uptimeMs: Long,
    val cpuTempC: Float?,
    val gpuTempC: Float?,
    val thermalStatus: Int?,
    val thermalHeadroom: Float?,
)

data class MemorySnapshot(
    val total: Long, val available: Long, val free: Long, val cached: Long, val buffers: Long,
    val swapTotal: Long, val swapFree: Long, val dirty: Long?, val active: Long?, val inactive: Long?,
) {
    val used get() = total - available
    val usedPercent get() = if (total > 0) used * 100f / total else 0f
    val swapUsed get() = swapTotal - swapFree
}

data class ZramSnapshot(val diskSize: Long?, val originalBytes: Long, val compressedBytes: Long, val memUsed: Long, val algorithm: String?) {
    val ratio: Float? get() = if (compressedBytes > 0) originalBytes.toFloat() / compressedBytes else null
}

data class PsiSnapshot(val memSome: Float?, val memFull: Float?, val cpuSome: Float?, val ioSome: Float?, val ioFull: Float?)

data class BatterySnapshot(
    val level: Int?,
    val temperatureC: Float?,
    val voltageMv: Int?,
    val currentMa: Int?,
    val status: String,
    val plugged: String?,
    val health: String,
    val technology: String?,
    val chargeCounterMah: Int?,
    val cycleCount: Int?,
    val charging: Boolean,
) {
    /** Estimated full charge from the fuel gauge counter and level. An estimate, never shown as measured. */
    val estimatedCapacityMah: Int?
        get() = if (chargeCounterMah != null && level != null && level >= 10) chargeCounterMah * 100 / level else null
}

data class StorageSnapshot(val total: Long, val free: Long, val filesystem: String?) {
    val used get() = total - free
}

/** Rolling history for graphs. Keys: cpu, gpu, gpuFreq, mem, swap, rx, tx, dr, dw, temp, freq:<policy>. */
data class History(val series: Map<String, List<Float>> = emptyMap()) {
    operator fun get(key: String): List<Float> = series[key].orEmpty()

    fun plus(values: Map<String, Float?>, cap: Int = 60): History {
        val next = HashMap(series)
        for ((k, v) in values) {
            if (v == null) continue
            val old = series[k].orEmpty()
            next[k] = if (old.size >= cap) old.drop(old.size - cap + 1) + v else old + v
        }
        return History(next)
    }
}

data class MonitorState(val snapshot: SystemSnapshot, val history: History)
