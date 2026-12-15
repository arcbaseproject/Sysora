package com.sysora.app.features.system

import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.systemViewModel

@Composable
fun SystemScreen() {
    val vm = systemViewModel()
    val state by vm.monitor.collectAsStateWithLifecycle()
    val hw by vm.hardware.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val s = state?.snapshot
    SysoraScreen("System", back = false) {
        item { SectionCard("Device", icon = Icons.Rounded.PhoneAndroid, subtitle = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}", onClick = { nav.go("device") }) }
        item { SectionCard("Kernel", icon = Icons.Rounded.Terminal, subtitle = hw?.kernel?.release, onClick = { nav.go("kernel") }) }
        item { SectionCard("Battery", icon = Icons.Rounded.BatteryChargingFull, subtitle = s?.battery?.let { "${it.level ?: "?"}% · ${it.status}" }, onClick = { nav.go("battery") }) }
        item { SectionCard("Storage", icon = Icons.Rounded.Storage, subtitle = s?.storage?.let { "${Format.bytes(it.free)} free of ${Format.bytes(it.total)}" }, onClick = { nav.go("storage") }) }
        item { SectionCard("Network", icon = Icons.Rounded.SwapVert, subtitle = "↓ ${Format.rate(s?.netRxBps)}  ↑ ${Format.rate(s?.netTxBps)}", onClick = { nav.go("network") }) }
    }
}
