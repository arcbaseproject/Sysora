package com.sysora.app.features.dashboard

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapVert
import com.sysora.app.core.design.AccessBanner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.Numeric
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraLogo
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.UsageBar
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.privileges.RootStatus
import com.sysora.app.core.privileges.ShizukuStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen() {
    val vm = systemViewModel()
    val state by vm.monitor.collectAsStateWithLifecycle()
    val hw by vm.hardware.collectAsStateWithLifecycle()
    val priv by vm.privileges.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val s = state?.snapshot
    val h = state?.history
    val f = settings.fahrenheit

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(16.dp),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SysoraLogo(size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Sysora", style = MaterialTheme.typography.headlineLarge)
                    Text("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(priv.modeLabel, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }

        if (priv.root != RootStatus.GRANTED && priv.shizuku != ShizukuStatus.READY) {
            item(span = StaggeredGridItemSpan.FullLine) {
                AccessBanner("Standard mode. Connect Shizuku or root to see CPU load, GPU stats and temperatures, and to unlock tuning.")
            }
        }

        item {
            SectionCard("CPU", icon = Icons.Rounded.DeveloperBoard, subtitle = hw?.cpu?.let { "${it.socModel.ifBlank { it.hardware }} · ${it.coreCount} cores" }, onClick = { nav.go("cpu") }) {
                Row { Metric("Usage", Format.percent(s?.cpuUsage), Modifier.weight(1f), emphasis = true); Metric("Temperature", Format.temp(s?.cpuTempC, f), Modifier.weight(1f)) }
                if (s != null && s.cpuUsage == null) UnavailableNote("Android blocks /proc/stat for apps.")
                LineGraph(h?.get("cpu").orEmpty(), max = 100f, description = "CPU usage history")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s?.coreFreqKHz?.forEachIndexed { i, khz ->
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text("$i · ${if (khz == null) "offline" else Format.khz(khz)}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium.merge(Numeric))
                        }
                    }
                }
            }
        }

        item {
            val gpu = hw?.gpu
            SectionCard("GPU", icon = Icons.Rounded.Layers, subtitle = gpu?.name ?: "Not detected", onClick = { nav.go("gpu") }) {
                if (gpu == null) UnavailableNote(if (priv.root == RootStatus.GRANTED) "This device exposes no readable GPU interface." else "No readable GPU interface. Root may expose it.")
                else {
                    Row { Metric("Load", Format.percent(s?.gpuUtil), Modifier.weight(1f), emphasis = true); Metric("Clock", Format.hz(s?.gpuFreqHz), Modifier.weight(1f)); Metric("Temp", Format.temp(s?.gpuTempC, f), Modifier.weight(1f)) }
                    LineGraph(h?.get("gpu").orEmpty(), max = 100f, description = "GPU load history")
                }
            }
        }

        item {
            val m = s?.memory
            SectionCard("Memory", icon = Icons.Rounded.Memory, onClick = { nav.go("memory") }) {
                if (m == null) UnavailableNote("Memory statistics unavailable.") else {
                    Row { Metric("RAM used", Format.bytes(m.used), Modifier.weight(1f), "of ${Format.bytes(m.total)}", emphasis = true); Metric("Available", Format.bytes(m.available), Modifier.weight(1f)) }
                    UsageBar(m.usedPercent / 100f, description = "RAM ${m.usedPercent.toInt()} percent used")
                    Text("Swap ${Format.bytes(m.swapUsed)} of ${Format.bytes(m.swapTotal)}", style = MaterialTheme.typography.bodySmall)
                    UsageBar(if (m.swapTotal > 0) m.swapUsed.toFloat() / m.swapTotal else null, color = MaterialTheme.colorScheme.tertiary)
                    s.zram?.let { z -> Text("ZRAM ${Format.bytes(z.originalBytes)} stored in ${Format.bytes(z.memUsed)}" + (z.ratio?.let { " · ${Format.decimal(it.toDouble())}:1" } ?: ""), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        item {
            val b = s?.battery
            SectionCard("Battery", icon = Icons.Rounded.BatteryChargingFull, subtitle = b?.let { listOfNotNull(it.status, it.plugged).joinToString(" · ") }, onClick = { nav.go("battery") }) {
                if (b == null) UnavailableNote("Battery information unavailable.") else {
                    Row {
                        Metric("Level", b.level?.let { "$it%" } ?: Format.NA, Modifier.weight(1f), emphasis = true)
                        Metric("Temperature", Format.temp(b.temperatureC, f), Modifier.weight(1f))
                        Metric("Current", b.currentMa?.let { "$it mA" } ?: Format.NA, Modifier.weight(1f))
                    }
                    UsageBar(b.level?.div(100f), color = if ((b.level ?: 100) <= 15) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
        }

        item {
            val st = s?.storage
            SectionCard("Storage", icon = Icons.Rounded.Storage, subtitle = st?.filesystem?.let { "/data · $it" }, onClick = { nav.go("storage") }) {
                if (st == null) UnavailableNote("Storage statistics unavailable.") else {
                    Metric("Used", Format.bytes(st.used), supporting = "${Format.bytes(st.free)} free of ${Format.bytes(st.total)}", emphasis = true)
                    UsageBar(st.used.toFloat() / st.total)
                    Text("I/O  read ${Format.rate(s.diskReadBps)} · write ${Format.rate(s.diskWriteBps)}", style = MaterialTheme.typography.bodySmall.merge(Numeric))
                }
            }
        }

        item {
            SectionCard("Network", icon = Icons.Rounded.SwapVert, onClick = { nav.go("network") }) {
                Row { Metric("Download", Format.rate(s?.netRxBps), Modifier.weight(1f)); Metric("Upload", Format.rate(s?.netTxBps), Modifier.weight(1f)) }
                LineGraph(h?.get("rx").orEmpty(), secondary = h?.get("tx").orEmpty(), description = "Network throughput history")
            }
        }

        item {
            SectionCard("System", icon = Icons.Rounded.PhoneAndroid, onClick = { nav.go("device") }) {
                InfoRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                InfoRow("Kernel", hw?.kernel?.release)
                InfoRow("Model", "${Build.MANUFACTURER} ${Build.MODEL}")
                InfoRow("Uptime", s?.let { Format.duration(it.uptimeMs) })
                InfoRow("Root", priv.root.label)
                InfoRow("Shizuku", priv.shizuku.label)
            }
        }
    }
}
