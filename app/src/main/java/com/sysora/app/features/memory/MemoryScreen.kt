package com.sysora.app.features.memory

import android.app.ActivityManager
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.UsageBar
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunableItems
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.privileges.Capability
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class LmkInfo(val properties: List<Pair<String, String>>?, val legacyMinfree: String?, val lowMemory: Boolean, val thresholdBytes: Long)

/** Read-only low-memory-killer diagnostics. Sysora never kills processes or "frees" RAM. */
class MemoryViewModel(c: AppContainer, private val am: ActivityManager) : ViewModel() {
    val lmk = c.privileges.state.map { st ->
        val props = c.privileges.backend(Capability.SHELL)?.exec("getprop")?.takeIf { it.ok }?.out?.lines()
            ?.mapNotNull { Regex("^\\[([^\\]]+)]: \\[(.*)]$").find(it.trim())?.destructured?.let { (k, v) -> k to v } }
            ?.filter { it.first.contains("lmk") }
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        LmkInfo(props, c.fs.read(listOf(MINFREE))[MINFREE], info.lowMemory, info.threshold)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    companion object { const val MINFREE = "/sys/module/lowmemorykiller/parameters/minfree" }
}

@Composable
fun MemoryScreen() {
    val sys = systemViewModel()
    val tvm = tunablesViewModel(Category.MEMORY)
    val context = androidx.compose.ui.platform.LocalContext.current
    val vm = containerViewModel { MemoryViewModel(it, context.getSystemService(ActivityManager::class.java)) }
    val state by sys.monitor.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val lmk by vm.lmk.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val s = state?.snapshot
    val m = s?.memory
    PlanHost(tvm.runner)

    SysoraScreen("Memory") {
        item {
            SectionCard("RAM", icon = Icons.Rounded.Memory) {
                if (m == null) { UnavailableNote("/proc/meminfo is not readable."); return@SectionCard }
                Row {
                    Metric("Used", Format.bytes(m.used), Modifier.weight(1f), "${m.usedPercent.toInt()}%", emphasis = true)
                    Metric("Available", Format.bytes(m.available), Modifier.weight(1f), emphasis = true)
                }
                UsageBar(m.usedPercent / 100f)
                LineGraph(state?.history?.get("mem").orEmpty(), max = 100f, description = "Memory usage history")
                InfoRow("Total", Format.bytes(m.total))
                InfoRow("Free", Format.bytes(m.free))
                InfoRow("Cached", Format.bytes(m.cached))
                InfoRow("Buffers", Format.bytes(m.buffers))
                InfoRow("Active / inactive", if (m.active != null && m.inactive != null) "${Format.bytes(m.active)} / ${Format.bytes(m.inactive)}" else null)
                InfoRow("Dirty", m.dirty?.let { Format.bytes(it) })
                Text("\"Available\" already counts reclaimable cache. Free RAM is not a goal: Android keeps memory full of cache on purpose.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SectionCard("Swap and ZRAM", icon = Icons.Rounded.Compress) {
                if (m != null) {
                    InfoRow("Swap used", "${Format.bytes(m.swapUsed)} of ${Format.bytes(m.swapTotal)}")
                    UsageBar(if (m.swapTotal > 0) m.swapUsed.toFloat() / m.swapTotal else null, color = MaterialTheme.colorScheme.tertiary)
                }
                val z = s?.zram
                if (z == null) UnavailableNote("ZRAM statistics are not readable at this privilege level, or ZRAM is not in use.")
                else {
                    InfoRow("Disk size", z.diskSize?.let { Format.bytes(it) })
                    InfoRow("Stored (uncompressed)", Format.bytes(z.originalBytes))
                    InfoRow("Compressed", Format.bytes(z.compressedBytes))
                    InfoRow("RAM used", Format.bytes(z.memUsed))
                    InfoRow("Compression ratio", z.ratio?.let { "${Format.decimal(it.toDouble())} : 1" })
                    InfoRow("Algorithm", z.algorithm)
                }
            }
        }
        item {
            SectionCard("Pressure and low-memory killer", icon = Icons.Rounded.Warning, expandable = true) {
                val p = s?.psi
                if (p == null) UnavailableNote("Pressure stall information is unavailable.")
                else {
                    InfoRow("Memory pressure (some, 10 s)", Format.percent(p.memSome, 2))
                    InfoRow("Memory pressure (full, 10 s)", Format.percent(p.memFull, 2))
                }
                lmk?.let { l ->
                    InfoRow("Android low-memory state", if (l.lowMemory) "Low" else "Normal")
                    InfoRow("Low-memory threshold", Format.bytes(l.thresholdBytes))
                    InfoRow("Legacy kernel LMK minfree", l.legacyMinfree ?: "Not present (lmkd in userspace)")
                    if (l.properties == null) UnavailableNote("lmkd properties need Shizuku or root.")
                    else if (l.properties.isEmpty()) UnavailableNote("No ro.lmk.* properties set; lmkd uses its defaults.")
                    else l.properties.forEach { (k, v) -> InfoRow(k, v, mono = true) }
                }
            }
        }
        tunableItems(tunables, tvm, settings.advancedMode, "No virtual memory parameters are readable at this privilege level.")
    }
}
