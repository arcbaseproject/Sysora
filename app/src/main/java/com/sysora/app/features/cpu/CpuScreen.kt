package com.sysora.app.features.cpu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.Numeric
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.UsageBar
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunableItems
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.hardware.Parsing
import com.sysora.app.core.optimization.Category
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class SchedulerInfo(val governors: Map<String, List<Pair<String, String>>>, val kernelSched: List<Pair<String, String>>)

/** Scheduler details are read once per visit: governor tunables of each policy and kernel.sched_* sysctls. Read-only. */
class CpuViewModel(c: AppContainer) : ViewModel() {
    val scheduler = c.hardware.filterNotNull().map { hw ->
        val govFiles = hw.cpu.policies.map { "${it.path}/scaling_governor" }
        val govs = c.fs.read(govFiles)
        val perPolicy = hw.cpu.policies.associate { p ->
            val gov = govs["${p.path}/scaling_governor"] ?: return@associate p.name to emptyList()
            val dir = "${p.path}/$gov"
            val names = c.fs.list(dir).orEmpty().sorted()
            val values = c.fs.read(names.map { "$dir/$it" })
            p.name to (listOf("governor" to gov) + names.mapNotNull { n -> values["$dir/$n"]?.let { n to it } })
        }
        val schedNames = c.fs.list("/proc/sys/kernel").orEmpty().filter { it.startsWith("sched_") }.sorted()
        val sched = c.fs.read(schedNames.map { "/proc/sys/kernel/$it" })
        SchedulerInfo(perPolicy, schedNames.mapNotNull { n -> sched["/proc/sys/kernel/$n"]?.let { "kernel.$n" to it } })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun CpuScreen() {
    val sys = systemViewModel()
    val vm = containerViewModel { CpuViewModel(it) }
    val tvm = tunablesViewModel(Category.CPU)
    val state by sys.monitor.collectAsStateWithLifecycle()
    val hw by sys.hardware.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val sched by vm.scheduler.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val s = state?.snapshot
    val cpu = hw?.cpu
    PlanHost(tvm.runner)

    SysoraScreen("CPU") {
        item {
            SectionCard("Processor", icon = Icons.Rounded.DeveloperBoard) {
                InfoRow("SoC", cpu?.let { "${it.socManufacturer} ${it.socModel}".trim().ifBlank { null } })
                InfoRow("Platform", cpu?.platform?.label)
                InfoRow("Hardware", cpu?.hardware)
                InfoRow("Architecture", cpu?.arch)
                InfoRow("ABIs", cpu?.abis?.joinToString())
                InfoRow("Cores", cpu?.coreCount?.toString())
                InfoRow("Clusters", cpu?.policies?.takeIf { it.isNotEmpty() }?.joinToString(" + ") { "${it.cpus.size}× ${it.coreName ?: "core"}" })
                InfoRow("Temperature", s?.cpuTempC?.let { Format.temp(it, settings.fahrenheit) } ?: hw?.cpuThermal?.let { "Sensor ${it.type} unreadable" })
                if (!cpu?.features.isNullOrEmpty()) InfoRow("Features", cpu!!.features.joinToString(" "))
            }
        }
        item {
            SectionCard("Utilization", icon = Icons.Rounded.Speed) {
                Metric("Total", Format.percent(s?.cpuUsage), emphasis = true)
                if (s != null && s.cpuUsage == null) UnavailableNote("Per-core load needs Shizuku or root: Android blocks /proc/stat for apps. Frequencies below are still live.")
                LineGraph(state?.history?.get("cpu").orEmpty(), max = 100f, description = "CPU usage history")
                s?.coreFreqKHz?.forEachIndexed { i, khz ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("cpu$i", Modifier.width(48.dp), style = MaterialTheme.typography.labelMedium.merge(Numeric))
                        Column(Modifier.weight(1f)) { UsageBar(s.coreUsage.getOrNull(i)?.div(100f), description = "Core $i load") }
                        Spacer(Modifier.width(12.dp))
                        Text(if (khz == null) "offline" else Format.khz(khz), Modifier.width(80.dp), style = MaterialTheme.typography.labelMedium.merge(Numeric))
                    }
                }
            }
        }
        items(cpu?.policies.orEmpty(), key = { it.name }) { p ->
            SectionCard(p.label, subtitle = listOfNotNull(p.coreName, p.capacity?.let { "capacity $it" }).joinToString(" · "), expandable = true) {
                val cur = s?.coreFreqKHz?.getOrNull(p.cpus.first())
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Metric("Current", Format.khz(cur), Modifier.weight(1f))
                    Metric("Hardware min", Format.khz(p.hwMinKHz), Modifier.weight(1f))
                    Metric("Hardware max", Format.khz(p.hwMaxKHz), Modifier.weight(1f))
                }
                LineGraph(state?.history?.get("freq:${p.name}").orEmpty(), max = p.hwMaxKHz?.div(1000f), description = "Frequency history for cluster ${p.name}")
                InfoRow("Cores", p.cpus.joinToString())
                InfoRow("Governors", p.governors.joinToString().ifBlank { null })
                InfoRow("Frequency steps", p.availableFreqs.takeIf { it.isNotEmpty() }?.let { "${it.size}: ${it.joinToString { f -> Format.khz(f) }}" })
            }
        }
        if (cpu != null && cpu.policies.isEmpty()) item { UnavailableNote("No cpufreq policies are readable on this device.") }
        item {
            SectionCard("Scheduler", icon = Icons.Rounded.Schedule, expandable = true, initiallyExpanded = false) {
                val sc = sched
                if (sc == null) UnavailableNote("Reading…")
                else {
                    sc.governors.forEach { (policy, values) ->
                        Text(policy, style = MaterialTheme.typography.labelLarge)
                        if (values.isEmpty()) UnavailableNote("Governor tunables not readable.")
                        values.forEach { (k, v) -> InfoRow(k, Parsing.selected(v), mono = true) }
                    }
                    Text("Kernel scheduler", style = MaterialTheme.typography.labelLarge)
                    if (sc.kernelSched.isEmpty()) UnavailableNote("No kernel.sched_* parameters readable. Many were removed in recent GKI kernels.")
                    sc.kernelSched.forEach { (k, v) -> InfoRow(k, v, mono = true) }
                }
            }
        }
        tunableItems(tunables, tvm, settings.advancedMode, "No CPU frequency controls are exposed by this kernel.")
    }
}
