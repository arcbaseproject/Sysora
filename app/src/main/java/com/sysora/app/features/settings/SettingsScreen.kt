package com.sysora.app.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.AppSettings
import com.sysora.app.core.common.ThemeMode
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.PlanRunner
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.privileges.RootStatus
import com.sysora.app.core.privileges.ShizukuStatus
import com.sysora.app.features.diagnostics.DiagnosticReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings = c.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    val privileges = c.privileges.state
    val originals = c.backups.originals.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val runner = PlanRunner(c.engine, viewModelScope)
    val repo = c.settings

    fun update(block: suspend com.sysora.app.core.common.SettingsRepository.() -> Unit) = viewModelScope.launch { repo.block() }
    fun connectShizuku() = c.privileges.requestShizukuPermission()
    fun disconnectShizuku() = c.privileges.disconnectShizuku()
    fun requestRoot() = viewModelScope.launch { if (!c.privileges.requestRoot()) runner.notify("Failed: root was not granted.") }
    fun releaseRoot() = viewModelScope.launch { c.privileges.releaseRoot() }
    fun restoreAll() = runner.previewWith { c.engine.restorePlan() }
    suspend fun report() = DiagnosticReport.build(c)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val vm = containerViewModel { SettingsViewModel(it) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val priv by vm.privileges.collectAsStateWithLifecycle()
    val originals by vm.originals.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    PlanHost(vm.runner)
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(vm.report().toByteArray()) } }.isSuccess }
            vm.runner.notify(if (ok) "Report exported." else "Failed: could not write the report.")
        }
    }

    SysoraScreen("Settings", back = false) {
        item {
            SectionCard("Privileges", icon = Icons.Rounded.AdminPanelSettings, subtitle = "Current mode: ${priv.modeLabel}") {
                InfoRow("Shizuku", priv.shizuku.label + if (priv.shizukuUid == 0) " (running as root)" else "")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (priv.shizuku) {
                        ShizukuStatus.READY -> OutlinedButton(onClick = vm::disconnectShizuku) { Text("Disconnect") }
                        ShizukuStatus.NOT_INSTALLED -> UnavailableNote("Install Shizuku and start it with wireless debugging or root.")
                        ShizukuStatus.NOT_RUNNING -> UnavailableNote("Start Shizuku from its app, then return here.")
                        ShizukuStatus.UNSUPPORTED -> UnavailableNote("Update Shizuku to version 11 or newer.")
                        ShizukuStatus.CONNECTING -> Text("Connecting…")
                        else -> Button(onClick = vm::connectShizuku) { Text("Authorize Shizuku") }
                    }
                }
                InfoRow("Root", priv.root.label)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (priv.root) {
                        RootStatus.GRANTED -> OutlinedButton(onClick = vm::releaseRoot) { Text("Stop using root") }
                        RootStatus.REQUESTING -> Text("Waiting for your root manager…")
                        else -> OutlinedButton(onClick = vm::requestRoot) { Text("Request root") }
                    }
                }
                Text("Shizuku enables app management, Android settings and protected readings. Root is needed to change kernel parameters. Sysora never runs arbitrary commands and only writes validated parameters.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToggleRow("Advanced mode", "Unlock advanced kernel parameters and show sysfs paths", s.advancedMode) { vm.update { setAdvanced(it) } }
            }
        }
        item {
            SectionCard("Appearance", icon = Icons.Rounded.Palette) {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(s.theme == m, { vm.update { setTheme(m) } }, SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size)) {
                            Text(m.name.lowercase().replaceFirstChar { it.uppercase() })
                        }
                    }
                }
                ToggleRow("Dynamic color", "Use colors from your wallpaper", s.dynamicColor) { vm.update { setDynamicColor(it) } }
                ToggleRow("AMOLED black", "Pure black backgrounds in dark theme", s.amoled) { vm.update { setAmoled(it) } }
                ToggleRow("Reduce motion", "Standard motion instead of expressive springs; no graph easing", s.reduceMotion) { vm.update { setReduceMotion(it) } }
            }
        }
        item {
            SectionCard("Monitoring", icon = Icons.Rounded.Timer) {
                Text("Refresh interval", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val opts = listOf(1000L, 2000L, 5000L)
                    opts.forEachIndexed { i, ms ->
                        SegmentedButton(s.refreshMs == ms, { vm.update { setRefreshMs(ms) } }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text("${ms / 1000} s") }
                    }
                }
                Text("Sampling runs only while a Sysora screen is visible.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Temperature unit", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!s.fahrenheit, { vm.update { setFahrenheit(false) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Celsius") }
                    SegmentedButton(s.fahrenheit, { vm.update { setFahrenheit(true) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Fahrenheit") }
                }
            }
        }
        item {
            SectionCard("Configuration", icon = Icons.Rounded.Backup) {
                InfoRow("Active changes", if (originals.isEmpty()) "None" else originals.size.toString())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = vm::restoreAll, enabled = originals.isNotEmpty()) { Text("Restore original settings") }
                    OutlinedButton(onClick = { nav.go("profiles") }) { Text("Backups and profiles") }
                    OutlinedButton(onClick = { nav.go("history") }) { Text("Operation history") }
                    OutlinedButton(onClick = { exporter.launch("sysora-report.json") }) { Text("Export diagnostics") }
                }
                Text("Back up the current configuration with Profiles › Save current values, then export it as a file.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SectionCard("About", icon = Icons.Rounded.Info) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { nav.go("about") }) { Text("About Sysora") }
                    TextButton(onClick = { nav.go("licenses") }) { Text("Open-source licenses") }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}
