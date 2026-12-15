package com.sysora.app.core.monitoring

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import com.sysora.app.core.common.SettingsRepository
import com.sysora.app.core.database.BatteryDao
import com.sysora.app.core.database.BatterySampleEntity
import com.sysora.app.core.hardware.GpuUtil
import com.sysora.app.core.hardware.HardwareProfile
import com.sysora.app.core.hardware.Parsing
import com.sysora.app.core.privileges.FileSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlin.math.abs

/**
 * Samples the system only while something collects [state] (UI visible). Collection stops 3 s after the last
 * subscriber leaves, so Sysora does no background polling. All file reads of one tick go out as one batch.
 */
class SystemMonitor(
    private val context: Context,
    private val fs: FileSource,
    hardware: StateFlow<HardwareProfile?>,
    settings: SettingsRepository,
    private val batteryDao: BatteryDao,
    scope: CoroutineScope,
) {
    @Volatile private var history = History()
    private var prevStat: Map<String, CpuTimes> = emptyMap()
    private var prevNet: Pair<Long, Long>? = null
    private var prevDisk: Pair<Long, Long>? = null
    private var prevTime = 0L
    private var lastBatteryLevel = -1
    private var lastBatteryWrite = 0L
    private val dataFs: String? by lazy { dataFilesystem() }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MonitorState?> =
        combine(hardware.filterNotNull(), settings.settings.map { it.refreshMs }.distinctUntilChanged()) { hw, ms -> hw to ms }
            .flatMapLatest { (hw, ms) ->
                flow {
                    while (true) {
                        val s = sample(hw)
                        history = history.plus(seriesOf(s, hw))
                        emit(MonitorState(s, history))
                        delay(ms)
                    }
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(scope, SharingStarted.WhileSubscribed(3_000), null)

    private suspend fun sample(hw: HardwareProfile): SystemSnapshot {
        val now = SystemClock.elapsedRealtime()
        val cores = 0 until hw.cpu.coreCount
        val freqPaths = cores.map { "/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq" }
        val zram = hw.zramDevices.firstOrNull()?.let { "/sys/block/$it" }
        val paths = buildList {
            add(STAT); add(MEMINFO); addAll(freqPaths)
            hw.gpu?.curFreqPath?.let(::add); hw.gpu?.utilPath?.let(::add)
            if (zram != null) { add("$zram/mm_stat"); add("$zram/disksize"); add("$zram/comp_algorithm") }
            if (hw.hasPsi) { add(PSI_MEM); add(PSI_CPU); add(PSI_IO) }
            hw.cpuThermal?.tempPath?.let(::add); hw.gpuThermal?.tempPath?.let(::add)
            hw.blockDevices.forEach { add("${it.path}/stat") }
        }
        val v = fs.read(paths)

        val stat = ProcParsers.procStat(v[STAT])
        val cpuUsage = ProcParsers.usage(prevStat["cpu"], stat["cpu"])
        val coreUsage = cores.map { ProcParsers.usage(prevStat["cpu$it"], stat["cpu$it"]) }
        if (stat.isNotEmpty()) prevStat = stat

        val mem = ProcParsers.memInfo(v[MEMINFO]).takeIf { "MemTotal" in it }?.let { m ->
            MemorySnapshot(
                total = m.getValue("MemTotal"), available = m["MemAvailable"] ?: m["MemFree"] ?: 0, free = m["MemFree"] ?: 0,
                cached = m["Cached"] ?: 0, buffers = m["Buffers"] ?: 0, swapTotal = m["SwapTotal"] ?: 0, swapFree = m["SwapFree"] ?: 0,
                dirty = m["Dirty"], active = m["Active"], inactive = m["Inactive"],
            )
        }

        val zramSnap = zram?.let { z ->
            ProcParsers.zramMmStat(v["$z/mm_stat"])?.let { (orig, compr, used) ->
                ZramSnapshot(v["$z/disksize"]?.toLongOrNull(), orig, compr, used, Parsing.selected(v["$z/comp_algorithm"]))
            }
        }

        val psi = if (hw.hasPsi) {
            val m = ProcParsers.psi(v[PSI_MEM]); val c = ProcParsers.psi(v[PSI_CPU]); val i = ProcParsers.psi(v[PSI_IO])
            if (m == null && c == null && i == null) null else PsiSnapshot(m?.first, m?.second, c?.first, i?.first, i?.second)
        } else null

        val dt = if (prevTime > 0) (now - prevTime) / 1000.0 else 0.0
        fun rate(cur: Long, prev: Long?) = if (prev != null && dt > 0 && cur >= prev) ((cur - prev) / dt).toLong() else null

        val rx = TrafficStats.getTotalRxBytes().takeIf { it >= 0 }
        val tx = TrafficStats.getTotalTxBytes().takeIf { it >= 0 }
        val netRx = rx?.let { rate(it, prevNet?.first) }
        val netTx = tx?.let { rate(it, prevNet?.second) }
        if (rx != null && tx != null) prevNet = rx to tx

        val disk = hw.blockDevices.mapNotNull { ProcParsers.blockStat(v["${it.path}/stat"]) }
            .takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.first } * 512 to l.sumOf { it.second } * 512 }
        val diskR = disk?.let { rate(it.first, prevDisk?.first) }
        val diskW = disk?.let { rate(it.second, prevDisk?.second) }
        if (disk != null) prevDisk = disk
        prevTime = now

        val gpu = hw.gpu
        val battery = readBattery()
        recordBattery(battery)
        val pm = context.getSystemService(PowerManager::class.java)

        return SystemSnapshot(
            timestamp = System.currentTimeMillis(),
            cpuUsage = cpuUsage,
            coreUsage = coreUsage,
            coreFreqKHz = freqPaths.map { v[it]?.toLongOrNull() },
            gpuUtil = gpu?.utilPath?.let { GpuUtil.parse(v[it], gpu.utilFormat) },
            gpuFreqHz = gpu?.curFreqPath?.let { v[it]?.toLongOrNull() }?.times(gpu.unitHz),
            memory = mem,
            zram = zramSnap,
            psi = psi,
            battery = battery,
            storage = readStorage(),
            diskReadBps = diskR, diskWriteBps = diskW,
            netRxBps = netRx, netTxBps = netTx, netRxTotal = rx, netTxTotal = tx,
            uptimeMs = now,
            cpuTempC = hw.cpuThermal?.let { Parsing.thermalCelsius(v[it.tempPath]) },
            gpuTempC = hw.gpuThermal?.let { Parsing.thermalCelsius(v[it.tempPath]) },
            thermalStatus = pm?.currentThermalStatus,
            thermalHeadroom = pm?.getThermalHeadroom(0)?.takeIf { !it.isNaN() },
        )
    }

    private fun seriesOf(s: SystemSnapshot, hw: HardwareProfile): Map<String, Float?> = buildMap {
        put("cpu", s.cpuUsage)
        put("gpu", s.gpuUtil)
        put("gpuFreq", s.gpuFreqHz?.let { it / 1_000_000f })
        put("mem", s.memory?.usedPercent)
        put("swap", s.memory?.takeIf { it.swapTotal > 0 }?.let { it.swapUsed * 100f / it.swapTotal })
        put("rx", s.netRxBps?.toFloat()); put("tx", s.netTxBps?.toFloat())
        put("dr", s.diskReadBps?.toFloat()); put("dw", s.diskWriteBps?.toFloat())
        put("temp", s.cpuTempC)
        put("batt", s.battery?.level?.toFloat())
        for (p in hw.cpu.policies) put("freq:${p.name}", s.coreFreqKHz.getOrNull(p.cpus.first())?.let { it / 1000f })
    }

    fun readBattery(): BatterySnapshot? {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val bm = context.getSystemService(BatteryManager::class.java)
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val currentRaw = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != Int.MIN_VALUE && it != 0 }
        val counter = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it != Int.MIN_VALUE && it > 0 }
        return BatterySnapshot(
            level = if (level >= 0 && scale > 0) level * 100 / scale else null,
            temperatureC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.div(10f),
            voltageMv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 },
            // CURRENT_NOW is specified in µA, but some devices report mA; values under 10 000 are treated as mA.
            currentMa = currentRaw?.let { if (abs(it) >= 10_000) it / 1000 else it },
            status = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                else -> "Unknown"
            },
            plugged = when (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
                else -> null
            },
            health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
                else -> "Unknown"
            },
            technology = i.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() },
            chargeCounterMah = counter?.div(1000),
            cycleCount = if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 } else null,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
        )
    }

    /** Persists a battery sample when the level changes or every 10 minutes, only while monitoring runs. */
    private suspend fun recordBattery(b: BatterySnapshot?) {
        val level = b?.level ?: return
        val now = System.currentTimeMillis()
        if (level == lastBatteryLevel && now - lastBatteryWrite < 10 * 60_000) return
        lastBatteryLevel = level; lastBatteryWrite = now
        batteryDao.insert(BatterySampleEntity(now, level, b.temperatureC, b.currentMa, b.charging))
        batteryDao.prune(now - 7L * 24 * 3600_000)
    }

    private fun readStorage(): StorageSnapshot? = runCatching {
        val s = StatFs(Environment.getDataDirectory().path)
        StorageSnapshot(s.totalBytes, s.availableBytes, dataFs)
    }.getOrNull()

    private fun dataFilesystem(): String? = runCatching {
        java.io.File("/proc/self/mounts").readLines().map { it.split(' ') }
            .lastOrNull { it.size > 2 && it[1] == "/data" }?.get(2)
    }.getOrNull()

    companion object {
        const val STAT = "/proc/stat"
        const val MEMINFO = "/proc/meminfo"
        const val PSI_MEM = "/proc/pressure/memory"
        const val PSI_CPU = "/proc/pressure/cpu"
        const val PSI_IO = "/proc/pressure/io"
    }
}
