package com.sysora.app.features.applications

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.PlanRunner
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.privileges.BackendSelector
import com.sysora.app.core.privileges.Capability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AppDetail(
    val app: AppInfo,
    val advice: PackageAdvice,
    val storage: AppStorage?,
    val permissions: List<PermissionState>,
    val background: String?,
    val compileStatus: String?,
)

class AppDetailViewModel(private val c: AppContainer, private val pkg: String) : ViewModel() {
    val runner = PlanRunner(c.engine, viewModelScope)
    private val _detail = MutableStateFlow<AppDetail?>(null)
    val detail = _detail.asStateFlow()
    val canShell = c.privileges.state.map { it.has(Capability.SHELL) }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _gone = MutableStateFlow(false)
    /** True once the package no longer exists (a user app uninstalled through Android's dialog). */
    val gone = _gone.asStateFlow()
    private val _compiling = MutableStateFlow(false)
    val compiling = _compiling.asStateFlow()

    init {
        viewModelScope.launch { runner.state.map { it.version }.collect { load() } }
        viewModelScope.launch { c.privileges.state.collect { load() } }
    }

    private suspend fun load() {
        val app = c.apps.get(pkg) ?: run { _gone.value = true; return }
        _detail.value = AppDetail(
            app = app,
            advice = c.apps.advice(app, c.apps.protectedPackages()),
            storage = c.apps.storage(pkg, app.uid),
            permissions = c.apps.permissions(pkg),
            background = c.access.read(Target.BackgroundOp(pkg)),
            compileStatus = c.apps.compileStatus(pkg),
        )
    }

    fun setEnabled(enabled: Boolean) {
        val d = _detail.value ?: return
        if (d.advice.risk == Risk.PROTECTED) return
        runner.preview(OpKind.PACKAGE, if (enabled) "Enable ${d.app.label}" else "Disable ${d.app.label}",
            listOf(Change(Target.PackageEnabled(pkg), if (enabled) "enabled" else "disabled", d.app.label, Constraint.Choice(listOf("enabled", "disabled")))))
    }

    fun reload() = viewModelScope.launch { load() }

    /** System apps only: removed for this user via the engine (protected packages refused there), restorable later. */
    fun setInstalled(installed: Boolean) {
        val d = _detail.value ?: return
        if (!d.app.system || d.advice.risk == Risk.PROTECTED && !installed) return
        runner.preview(OpKind.PACKAGE, if (installed) "Restore ${d.app.label}" else "Uninstall ${d.app.label}",
            listOf(Change(Target.PackageInstalled(pkg), if (installed) "installed" else "removed", d.app.label, Constraint.Choice(listOf("installed", "removed")))))
    }

    fun setPermission(p: PermissionState, grant: Boolean) {
        val d = _detail.value ?: return
        runner.preview(OpKind.PACKAGE, if (grant) "Grant permission" else "Revoke permission",
            listOf(Change(Target.Permission(pkg, p.name), if (grant) "granted" else "revoked", "${d.app.label}: ${p.label}", Constraint.Choice(listOf("granted", "revoked")))))
    }

    fun setBackground(allow: Boolean) {
        val d = _detail.value ?: return
        runner.preview(OpKind.PACKAGE, if (allow) "Allow background activity" else "Restrict background activity",
            listOf(Change(Target.BackgroundOp(pkg), if (allow) "allow" else "ignore", "${d.app.label}: background", Constraint.Choice(listOf("allow", "ignore", "default")))))
    }

    fun compile(mode: String) {
        require(mode in COMPILE_MODES || mode == "reset")
        _compiling.value = true
        viewModelScope.launch {
            val cmd = if (mode == "reset") "cmd package compile --reset $pkg" else "cmd package compile -m $mode -f $pkg"
            val r = c.engine.runAction("Compile ${_detail.value?.app?.label ?: pkg} ($mode)", "compile:$pkg", Capability.SHELL, cmd, 180_000)
            _compiling.value = false
            runner.notify(if (r.ok) "Compilation ($mode) finished." else "Failed: ${r.message}")
        }
    }

    fun grantUsageAccess(open: () -> Unit) = viewModelScope.launch { if (!c.apps.grantUsageAccess()) open(); load() }

    companion object { val COMPILE_MODES = listOf("speed-profile", "speed", "verify") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppDetailScreen(pkg: String) {
    val vm = containerViewModel("app-$pkg") { AppDetailViewModel(it, pkg) }
    val detail by vm.detail.collectAsStateWithLifecycle()
    val canShell by vm.canShell.collectAsStateWithLifecycle()
    val compiling by vm.compiling.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDisable by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    val gone by vm.gone.collectAsStateWithLifecycle()
    val nav = com.sysora.app.core.design.LocalNavigator.current
    LaunchedEffect(gone) { if (gone) nav.back() }
    // Android's uninstall dialog for user apps; reload afterwards to see whether it was confirmed.
    val uninstaller = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.reload() }
    PlanHost(vm.runner)
    val d = detail
    val shellNote = BackendSelector.missingMessage(Capability.SHELL)

    SysoraScreen(d?.app?.label ?: pkg) {
        if (d == null) { item { UnavailableNote("Loading…") }; return@SysoraScreen }
        val a = d.app
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(pkg, 56)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.pkg, style = MaterialTheme.typography.bodyMedium)
                    Text("${a.versionName ?: "?"} (${a.versionCode}) · ${if (a.system) "System" else "User"} app", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            SectionCard("State", icon = Icons.Rounded.Block, subtitle = if (a.installed) d.advice.risk.label else "Removed for this user") {
                if (!a.installed) {
                    Text("This system app was uninstalled for your user. Its files are still on the system image and its data was kept, so it can be restored.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { vm.setInstalled(true) }, enabled = canShell) { Text("Restore") }
                    if (!canShell) UnavailableNote(shellNote)
                    return@SectionCard
                }
                Text(d.advice.description, style = MaterialTheme.typography.bodyMedium)
                Text(d.advice.consequence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", Modifier.weight(1f))
                    Switch(
                        checked = a.enabled,
                        onCheckedChange = { if (it) vm.setEnabled(true) else confirmDisable = true },
                        enabled = canShell && d.advice.risk != Risk.PROTECTED,
                        modifier = Modifier.semantics { contentDescription = "Application enabled" },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Background activity")
                        Text(when (d.background) { "ignore" -> "Restricted"; "allow" -> "Allowed"; "default" -> "System default"; null -> "Unknown"; else -> d.background }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = d.background != "ignore",
                        onCheckedChange = { vm.setBackground(it) },
                        enabled = canShell && d.background != null && d.advice.risk != Risk.PROTECTED,
                        modifier = Modifier.semantics { contentDescription = "Allow background activity" },
                    )
                }
                if (!canShell) UnavailableNote(shellNote)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }) { Text("Open in Android settings") }
                    if (d.advice.risk != Risk.PROTECTED) OutlinedButton(
                        onClick = { if (a.system) confirmUninstall = true else uninstaller.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) },
                        enabled = !a.system || canShell,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Uninstall") }
                }
            }
        }
        if (!a.installed) return@SysoraScreen // storage, compilation and permissions don't apply until restored
        item {
            SectionCard("Details", icon = Icons.Rounded.Info, expandable = true, initiallyExpanded = false) {
                InfoRow("UID", a.uid.toString())
                InfoRow("Target SDK", a.targetSdk.toString())
                InfoRow("Installed", java.text.DateFormat.getDateTimeInstance().format(a.firstInstall))
                InfoRow("Updated", java.text.DateFormat.getDateTimeInstance().format(a.lastUpdate))
                InfoRow("APK size", Format.bytes(a.apkBytes))
            }
        }
        item {
            SectionCard("Storage", icon = Icons.Rounded.Storage) {
                val s = d.storage
                if (s == null) {
                    UnavailableNote("App sizes need usage access.")
                    OutlinedButton(onClick = { vm.grantUsageAccess { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }) { Text("Grant usage access") }
                } else {
                    InfoRow("App", Format.bytes(s.appBytes))
                    InfoRow("Data", Format.bytes(s.dataBytes))
                    InfoRow("Cache", Format.bytes(s.cacheBytes))
                }
            }
        }
        item {
            SectionCard("Compilation", icon = Icons.Rounded.Build, subtitle = "ART ahead-of-time compilation") {
                InfoRow("Current filter", d.compileStatus ?: if (canShell) "Not reported on this Android version" else null)
                Text("speed-profile compiles hot code from usage profiles (Android's default). speed compiles everything: faster first runs, more storage. verify removes compiled code.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppDetailViewModel.COMPILE_MODES.forEach { m -> OutlinedButton(onClick = { vm.compile(m) }, enabled = canShell && !compiling) { Text(m) } }
                    TextButton(onClick = { vm.compile("reset") }, enabled = canShell && !compiling) { Text("Reset") }
                }
                if (compiling) Text("Compiling… this can take a minute.", style = MaterialTheme.typography.bodySmall)
                if (!canShell) UnavailableNote(shellNote)
            }
        }
        item { SectionCard("Permissions", icon = Icons.Rounded.Key, subtitle = "${d.permissions.count { it.granted }} of ${d.permissions.size} granted") {
            if (d.permissions.isEmpty()) UnavailableNote("No permissions requested.")
            if (!canShell && d.permissions.any { it.runtime }) UnavailableNote("Changing runtime permissions needs Shizuku or root.")
        } }
        items(d.permissions, key = { it.name }) { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.label, style = MaterialTheme.typography.bodyMedium)
                    Text(p.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                if (p.runtime) Switch(p.granted, { vm.setPermission(p, it) }, enabled = canShell && d.advice.risk != Risk.PROTECTED, modifier = Modifier.semantics { contentDescription = "${p.label} granted" })
                else Text(if (p.granted) "Granted" else "Not granted", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (confirmUninstall && d != null) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text("Uninstall ${d.app.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(d.advice.description)
                    Text(d.advice.consequence)
                    Text("This is a system app, so it is removed for your user only. Its data is kept and you can restore it from Apps › Removed. A factory reset also brings it back.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { confirmUninstall = false; vm.setInstalled(false) }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { confirmUninstall = false }) { Text("Cancel") } },
        )
    }

    if (confirmDisable && d != null) {
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text("Disable ${d.app.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(d.advice.description)
                    Text(d.advice.consequence)
                    Text("Disabling is reversible. The app and its data stay installed.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { confirmDisable = false; vm.setEnabled(false) }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text("Cancel") } },
        )
    }
}
