package com.sysora.app.features.gpu

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunableItems
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.optimization.Category

@Composable
fun GpuScreen() {
    val sys = systemViewModel()
    val tvm = tunablesViewModel(Category.GPU)
    val state by sys.monitor.collectAsStateWithLifecycle()
    val hw by sys.hardware.collectAsStateWithLifecycle()
    val priv by sys.privileges.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val s = state?.snapshot
    val gpu = hw?.gpu
    PlanHost(tvm.runner)

    SysoraScreen("GPU") {
        if (gpu == null) {
            item {
                SectionCard("GPU", icon = Icons.Rounded.Layers) {
                    UnavailableNote("No supported GPU interface was found (Adreno KGSL, Mali/Immortalis kbase, PowerVR devfreq, /sys/kernel/gpu or generic devfreq).")
                    if (priv.modeLabel == "Standard") UnavailableNote("Most GPU nodes are blocked for apps by SELinux. Connect Shizuku or root, then reopen this screen.")
                }
            }
            return@SysoraScreen
        }
        item {
            SectionCard(gpu.name, icon = Icons.Rounded.Layers, subtitle = "${gpu.family.label} · ${gpu.adapter}") {
                Row {
                    Metric("Load", Format.percent(s?.gpuUtil), Modifier.weight(1f), emphasis = true)
                    Metric("Clock", Format.hz(s?.gpuFreqHz), Modifier.weight(1f), emphasis = true)
                }
                Text("Load", style = MaterialTheme.typography.labelMedium)
                if (gpu.utilPath == null) UnavailableNote("This driver does not report utilization.")
                else LineGraph(state?.history?.get("gpu").orEmpty(), max = 100f, description = "GPU load history")
                Text("Clock (MHz)", style = MaterialTheme.typography.labelMedium)
                LineGraph(state?.history?.get("gpuFreq").orEmpty(), max = gpu.availableFreqs.maxOrNull()?.let { it * gpu.unitHz / 1_000_000f }, color = MaterialTheme.colorScheme.tertiary, description = "GPU clock history")
            }
        }
        item {
            SectionCard("Details", expandable = true) {
                InfoRow("Family", gpu.family.label)
                InfoRow("Driver interface", gpu.adapter)
                InfoRow("Temperature", s?.gpuTempC?.let { Format.temp(it, settings.fahrenheit) } ?: hw?.gpuThermal?.let { "Sensor ${it.type} unreadable" })
                InfoRow("Frequency range", gpu.availableFreqs.takeIf { it.isNotEmpty() }?.let { "${Format.hz(it.first() * gpu.unitHz)} – ${Format.hz(it.last() * gpu.unitHz)}" })
                InfoRow("Frequency steps", gpu.availableFreqs.takeIf { it.isNotEmpty() }?.joinToString { (it * gpu.unitHz / 1_000_000).toString() }?.let { "$it MHz" })
                InfoRow("Governors", gpu.availableGovernors.joinToString().ifBlank { null })
                if (settings.advancedMode) {
                    InfoRow("Clock node", gpu.curFreqPath, mono = true)
                    InfoRow("Load node", gpu.utilPath, mono = true)
                }
            }
        }
        tunableItems(tunables, tvm, settings.advancedMode, "This GPU driver exposes no frequency or governor controls Sysora can validate.")
    }
}
