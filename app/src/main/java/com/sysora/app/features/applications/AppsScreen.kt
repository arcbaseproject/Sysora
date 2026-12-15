package com.sysora.app.features.applications

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.LocalContainer
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AppFilter(val label: String) { ALL("All"), USER("User"), SYSTEM("System"), DISABLED("Disabled"), REMOVED("Removed") }
enum class AppSort(val label: String) { NAME("Name"), SIZE("APK size"), INSTALLED("Install date"), UPDATED("Last update") }

class AppsViewModel(private val c: AppContainer) : ViewModel() {
    private val _apps = MutableStateFlow<List<AppInfo>?>(null)
    val apps = _apps.asStateFlow()

    fun reload() = viewModelScope.launch { _apps.value = c.apps.list() }

    companion object {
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

    SysoraScreen("Applications", back = false, actions = {
        Box {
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
                Text(shown?.let { "${it.size} apps" } ?: "Loading…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (shown != null && shown.isEmpty()) item { UnavailableNote("No apps match.") }
        items(shown.orEmpty(), key = { it.pkg }) { a ->
            Row(
                Modifier.fillMaxWidth().clickable { nav.go("app/${a.pkg}") }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(a.pkg)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(a.versionName, Format.bytes(a.apkBytes)).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                if (!a.installed) Badge("Removed", MaterialTheme.colorScheme.errorContainer)
                else if (!a.enabled) Badge("Disabled", MaterialTheme.colorScheme.errorContainer)
                else if (a.system) Badge("System", MaterialTheme.colorScheme.secondaryContainer)
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(shape = MaterialTheme.shapes.small, color = color) { Text(text, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall) }
}
