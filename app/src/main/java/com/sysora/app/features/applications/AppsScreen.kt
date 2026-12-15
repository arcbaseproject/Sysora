package com.sysora.app.features.applications

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.PlanRunner
import com.sysora.app.core.design.LocalContainer
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.privileges.BackendSelector
import com.sysora.app.core.privileges.Capability
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppFilter(val label: String) { ALL("All"), USER("User"), SYSTEM("System"), DISABLED("Disabled"), REMOVED("Removed") }
enum class AppSort(val label: String) { NAME("Name"), SIZE("APK size"), INSTALLED("Install date"), UPDATED("Last update") }

class AppsViewModel(private val c: AppContainer) : ViewModel() {
    private val _apps = MutableStateFlow<List<AppInfo>?>(null)
    val apps = _apps.asStateFlow()

    val runner = PlanRunner(c.engine, viewModelScope)
    val canShell = c.privileges.state.map { it.has(Capability.SHELL) }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun reload() = viewModelScope.launch { _apps.value = c.apps.list() }

    fun selectionBlock(a: AppInfo) = blockReason(a, c.apps.protectionReason(a.pkg), canShell.value)

    /**
     * Removes the selected system apps for this user in one engine batch (validated, verified, rolled back on failure,
     * restorable from Removed). The caller already confirmed. User apps are returned to go through Android's own dialog.
     */
    fun uninstall(apps: List<AppInfo>, thenUserApps: (List<String>) -> Unit) = viewModelScope.launch {
        val system = apps.filter { it.system }
        if (system.isNotEmpty()) {
            val plan = c.engine.preview(OpKind.PACKAGE, "Uninstall ${system.size} system app${if (system.size == 1) "" else "s"}",
                system.map { Change(Target.PackageInstalled(it.pkg), "removed", it.label, Constraint.Choice(listOf("installed", "removed"))) })
            val skipped = plan.items.count { it.error != null }
            val r = c.engine.apply(plan)
            runner.notify(PlanRunner.describe(r) + if (skipped > 0) " Skipped $skipped that can't be removed." else "")
        }
        _apps.value = c.apps.list()
        thenUserApps(apps.filter { !it.system }.map { it.pkg })
    }

    companion object {
        /** Why an app can't join a batch uninstall, or null if it can. */
        fun blockReason(a: AppInfo, protection: String?, canShell: Boolean): String? = when {
            !a.installed -> "${a.label} is already removed."
            protection != null -> "${a.label}: $protection"
            a.system && !canShell -> "${a.label}: ${BackendSelector.missingMessage(Capability.SHELL)}"
            else -> null
        }

        fun filter(list: List<AppInfo>, query: String, f: AppFilter, sort: AppSort): List<AppInfo> {
            val q = query.trim().lowercase()
            return list.filter { a ->
                (q.isEmpty() || q in a.label.lowercase() || q in a.pkg.lowercase()) && when (f) {
                    AppFilter.ALL -> a.installed
                    AppFilter.USER -> a.installed && !a.system
                    AppFilter.SYSTEM -> a.installed && a.system
                    AppFilter.DISABLED -> a.installed && !a.enabled
                    AppFilter.REMOVED -> !a.installed
                }
            }.let { l ->
                when (sort) {
                    AppSort.NAME -> l
                    AppSort.SIZE -> l.sortedByDescending { it.apkBytes }
                    AppSort.INSTALLED -> l.sortedByDescending { it.firstInstall }
                    AppSort.UPDATED -> l.sortedByDescending { it.lastUpdate }
                }
            }
        }
    }
}

@Composable
fun AppIcon(pkg: String, size: Int = 40) {
    val repo = LocalContainer.current.apps
    val icon by produceState<ImageBitmap?>(null, pkg) { value = repo.icon(pkg) }
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        icon?.let { Image(it, contentDescription = null, Modifier.size(size.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppsScreen() {
    val vm = containerViewModel { AppsViewModel(it) }
    val apps by vm.apps.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(AppSort.NAME) }
    var sortMenu by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { vm.reload(); onPauseOrDispose { } }
    val shown = apps?.let { AppsViewModel.filter(it, query, filter, sort) }
    var selected by rememberSaveable(stateSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })) { mutableStateOf(emptySet()) }
    var confirm by remember { mutableStateOf(false) }
    // User apps go through Android's uninstall dialog, one after another.
    // Not saveable on purpose: after recreation the effect would reopen a dialog that is still showing.
    var userQueue by remember { mutableStateOf(emptyList<String>()) }
    val uninstaller = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { userQueue = userQueue.drop(1); vm.reload() }
    LaunchedEffect(userQueue) { userQueue.firstOrNull()?.let { uninstaller.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:$it"))) } }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    PlanHost(vm.runner)
    fun toggle(a: AppInfo) {
        if (a.pkg in selected) { selected = selected - a.pkg; return }
        vm.selectionBlock(a)?.let { vm.runner.notify(it); return }
        selected = selected + a.pkg
    }

    SysoraScreen(if (selected.isEmpty()) "Applications" else "${selected.size} selected", back = false, actions = {
        if (selected.isNotEmpty()) {
            TextButton(onClick = { confirm = true }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) }
            IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Rounded.Close, "Clear selection") }
        } else Box {
            IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
            DropdownMenu(sortMenu, { sortMenu = false }) {
                AppSort.entries.forEach { s -> DropdownMenuItem(text = { Text(s.label + if (s == sort) "  ✓" else "") }, onClick = { sort = s; sortMenu = false }) }
            }
        }
    }) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search name or package") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppFilter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, label = { Text(f.label) }) }
                }
                Text(shown?.let { "${it.size} apps · long-press to select several" } ?: "Loading…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (shown != null && shown.isEmpty()) item { UnavailableNote("No apps match.") }
        items(shown.orEmpty(), key = { it.pkg }) { a ->
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClickLabel = if (selected.isEmpty()) "Open details" else "Toggle selection",
                        onLongClickLabel = "Select",
                        onLongClick = { toggle(a) },
                        onClick = { if (selected.isEmpty()) nav.go("app/${a.pkg}") else toggle(a) },
                    )
                    .semantics { this.selected = a.pkg in selected }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(a.pkg)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(a.versionName, Format.bytes(a.apkBytes)).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                if (selected.isNotEmpty()) Checkbox(a.pkg in selected, onCheckedChange = null)
                else if (!a.installed) Badge("Removed", MaterialTheme.colorScheme.errorContainer)
                else if (!a.enabled) Badge("Disabled", MaterialTheme.colorScheme.errorContainer)
                else if (a.system) Badge("System", MaterialTheme.colorScheme.secondaryContainer)
            }
        }
    }
    if (confirm) {
        val chosen = apps.orEmpty().filter { it.pkg in selected }
        ConfirmBatch(chosen, onDismiss = { confirm = false }) {
            confirm = false
            selected = emptySet()
            vm.uninstall(chosen) { userQueue = it }
        }
    }
}

@Composable
private fun ConfirmBatch(apps: List<AppInfo>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val system = apps.count { it.system }
    val user = apps.size - system
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Uninstall ${apps.size} app${if (apps.size == 1) "" else "s"}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(apps.take(8).joinToString(", ") { it.label } + if (apps.size > 8) " and ${apps.size - 8} more" else "")
                if (system > 0) Text("System apps ($system): removed for your user only, with data kept. Restore them from the Removed filter.", style = MaterialTheme.typography.bodySmall)
                if (user > 0) Text("User apps ($user): Android asks you to confirm each one, and their data is deleted.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = onConfirm) { Text("Uninstall") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(shape = MaterialTheme.shapes.small, color = color) { Text(text, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall) }
}
