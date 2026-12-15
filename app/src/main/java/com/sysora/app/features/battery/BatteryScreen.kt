package com.sysora.app.features.battery

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

/** Fuel-gauge capacity in µAh as reported by the kernel driver. Values are reported, not measured by Sysora. */
data class GaugeInfo(val fullUah: Long?, val designUah: Long?) {
    val healthPercent get() = if (fullUah != null && designUah != null && designUah > 0) fullUah * 100f / designUah else null
}

class BatteryViewModel(c: AppContainer) : ViewModel() {
    val history = c.db.battery().observeSince(System.currentTimeMillis() - 48 * 3600_000L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val gauge = flow {
        val base = "/sys/class/power_supply/battery"
        val v = c.fs.read(listOf("$base/charge_full", "$base/charge_full_design"))
        emit(GaugeInfo(v["$base/charge_full"]?.toLongOrNull()?.takeIf { it > 0 }, v["$base/charge_full_design"]?.toLongOrNull()?.takeIf { it > 0 }))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun BatteryScreen() {
    val sys = systemViewModel()
    val vm = containerViewModel { BatteryViewModel(it) }
    val tvm = tunablesViewModel(Category.POWER)
    val state by sys.monitor.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val gauge by vm.gauge.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val b = state?.snapshot?.battery
    val f = settings.fahrenheit
    PlanHost(tvm.runner)

    SysoraScreen("Battery") {
        item {
            SectionCard("Status", icon = Icons.Rounded.BatteryChargingFull, subtitle = "Measured by Android's battery service") {
                if (b == null) { UnavailableNote("Battery information unavailable."); return@SectionCard }
                Row {
                    Metric("Level", b.level?.let { "$it%" } ?: Format.NA, Modifier.weight(1f), emphasis = true)
                    Metric("Temperature", Format.temp(b.temperatureC, f), Modifier.weight(1f), emphasis = true)
                }
                UsageBar(b.level?.div(100f))
                InfoRow("Status", b.status)
                InfoRow("Power source", b.plugged ?: "Battery")
                InfoRow("Voltage", b.voltageMv?.let { "${it} mV" })
                InfoRow("Current (instantaneous)", b.currentMa?.let { "$it mA" })
                InfoRow("Power (computed V × I)", if (b.voltageMv != null && b.currentMa != null) "${Format.decimal(b.voltageMv * b.currentMa / 1_000_000.0)} W" else null)
                InfoRow("Technology", b.technology)
            }
        }
        item {
            SectionCard("Health and capacity", icon = Icons.Rounded.HealthAndSafety) {
                if (b == null) return@SectionCard
                InfoRow("Health (reported)", b.health)
                InfoRow("Charge cycles (reported)", b.cycleCount?.toString() ?: if (android.os.Build.VERSION.SDK_INT < 34) "Needs Android 14" else null)
                InfoRow("Remaining charge (fuel gauge)", b.chargeCounterMah?.let { "$it mAh" })
                InfoRow("Full capacity (estimated from charge ÷ level)", b.estimatedCapacityMah?.let { "≈ $it mAh" })
                val g = gauge
                InfoRow("Full charge capacity (fuel gauge)", g?.fullUah?.let { "${it / 1000} mAh" })
                InfoRow("Design capacity (fuel gauge)", g?.designUah?.let { "${it / 1000} mAh" })
                InfoRow("Capacity vs design", g?.healthPercent?.let { Format.percent(it, 1) })
                if (g?.fullUah == null) UnavailableNote("Fuel-gauge capacity files need Shizuku or root, and not every kernel exposes them.")
                Text("Estimated values are derived from other readings and can be off by several percent.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SectionCard("History (48 h)", icon = Icons.Rounded.History) {
                if (history.size < 2) UnavailableNote("Sysora records battery level only while it is open, so history builds up as you use the app.")
                else {
                    Text("Level", style = MaterialTheme.typography.labelMedium)
                    LineGraph(history.map { it.level.toFloat() }, max = 100f, capacity = history.size, description = "Battery level history")
                    Text("Temperature", style = MaterialTheme.typography.labelMedium)
                    LineGraph(history.mapNotNull { it.temperatureC }, capacity = history.size, color = MaterialTheme.colorScheme.tertiary, description = "Battery temperature history")
                    Text("${history.size} samples from ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(history.first().timestamp)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }) { Text("Battery Saver settings") }
                OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }) { Text("Battery usage") }
            }
        }
        tunableItems(tunables, tvm, settings.advancedMode, "No Android power settings available.")
    }
}
