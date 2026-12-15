package com.sysora.app.features.performance

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.systemViewModel

@Composable
fun PerformanceScreen() {
    val vm = systemViewModel()
    val state by vm.monitor.collectAsStateWithLifecycle()
    val hw by vm.hardware.collectAsStateWithLifecycle()
    val changes by vm.activeChanges.collectAsStateWithLifecycle(emptyList())
    val nav = LocalNavigator.current
    val s = state?.snapshot
    SysoraScreen("Performance", back = false) {
        item { SectionCard("Profiles", icon = Icons.Rounded.Tune, subtitle = if (changes.isEmpty()) "Device defaults · no active changes" else "${changes.size} parameter(s) changed from original", onClick = { nav.go("profiles") }) }
        item { SectionCard("CPU", icon = Icons.Rounded.DeveloperBoard, subtitle = listOfNotNull(s?.cpuUsage?.let { "${Format.percent(it)} load" }, hw?.cpu?.let { "${it.coreCount} cores" }, hw?.cpu?.policies?.size?.let { "$it clusters" }).joinToString(" · "), onClick = { nav.go("cpu") }) }
        item { SectionCard("GPU", icon = Icons.Rounded.Layers, subtitle = hw?.gpu?.let { "${it.name} · ${Format.hz(s?.gpuFreqHz)}" } ?: "Not detected", onClick = { nav.go("gpu") }) }
        item { SectionCard("Memory", icon = Icons.Rounded.Memory, subtitle = s?.memory?.let { "${Format.bytes(it.used)} used of ${Format.bytes(it.total)}" }, onClick = { nav.go("memory") }) }
        item { SectionCard("Diagnostics", icon = Icons.Rounded.MonitorHeart, subtitle = "Benchmarks, thermals, memory pressure, reports", onClick = { nav.go("diagnostics") }) }
    }
}
