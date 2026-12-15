package com.sysora.app.features.profiles

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Rocket
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SectionHeader
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.optimization.Profile
import java.text.DateFormat
import java.util.Date

@Composable
fun profilesViewModel() = containerViewModel("profiles") { ProfilesViewModel(it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen() {
    val vm = profilesViewModel()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val originals by vm.originals.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val resolver = LocalContext.current.contentResolver
    var exporting by remember { mutableStateOf<Profile?>(null) }
    var naming by remember { mutableStateOf(false) }
    PlanHost(vm.runner)

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = exporting; exporting = null
        if (uri != null && p != null) vm.export(p, uri, resolver)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.import(uri, resolver) }

    SysoraScreen("Profiles", actions = {
        IconButton(onClick = { nav.go("compare") }) { Icon(Icons.Rounded.Compare, "Compare profiles") }
        IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }) { Icon(Icons.Rounded.FileOpen, "Import profile") }
    }) {
        item {
            Text("Profiles are built from what this device supports. Applying always shows the exact changes first and verifies each one. Nothing is applied automatically or at boot; a reboot returns kernel values to the device defaults.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            SectionCard("Active changes", icon = Icons.Rounded.Restore, subtitle = if (originals.isEmpty()) "Everything is at its original value" else "${originals.size} value(s) differ from the original") {
                originals.take(8).forEach { InfoRow(it.label, "was ${it.value}") }
                if (originals.size > 8) Text("and ${originals.size - 8} more", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::restoreAll, enabled = originals.isNotEmpty()) { Text("Restore original values") }
                    OutlinedButton(onClick = { nav.go("history") }) { Icon(Icons.Rounded.History, null); Text("  History") }
                }
            }
        }
        item { SectionHeader("Built-in") }
        items(profiles.filter { it.builtIn }, key = { it.id }) { p -> ProfileCard(p, vm, onExport = { exporting = p; exportLauncher.launch("sysora-${p.id}.json") }) }
        item { SectionHeader("Custom") }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { nav.go("profile/new") }) { Icon(Icons.Rounded.Add, null); Text("  New profile") }
                OutlinedButton(onClick = { naming = true }) { Text("Save current values") }
            }
        }
        val custom = profiles.filter { !it.builtIn }
        if (custom.isEmpty()) item { UnavailableNote("No custom profiles yet.") }
        items(custom, key = { it.id }) { p ->
            ProfileCard(p, vm, onExport = { exporting = p; exportLauncher.launch("sysora-${p.name.replace(Regex("[^A-Za-z0-9]+"), "-").lowercase()}.json") },
                onEdit = { nav.go("profile/${p.dbId}") }, onDelete = { vm.delete(p) })
        }
    }

    if (naming) {
        var name by remember { mutableStateOf("Backup ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save current values") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { naming = false; vm.captureCurrent(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileCard(p: Profile, vm: ProfilesViewModel, onExport: () -> Unit, onEdit: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    val icon = when (p.id) {
        "balanced" -> Icons.Rounded.Balance
        "performance" -> Icons.Rounded.Rocket
        "battery" -> Icons.Rounded.BatterySaver
        "gaming" -> Icons.Rounded.SportsEsports
        else -> Icons.Rounded.Tune
    }
    SectionCard(p.name, icon = icon, subtitle = "${p.entries.size} setting(s)", expandable = true, initiallyExpanded = false) {
        Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (p.entries.isEmpty()) UnavailableNote(if (p.id == "balanced") "Nothing to restore: no changes are active." else "This device exposes none of the parameters this profile uses.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.preview(p) }, enabled = p.entries.isNotEmpty()) { Text("Preview and apply") }
            OutlinedButton(onClick = onExport, enabled = p.entries.isNotEmpty()) { Text("Export") }
            if (onEdit != null) OutlinedButton(onClick = onEdit) { Text("Edit") }
            if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
        }
    }
}
