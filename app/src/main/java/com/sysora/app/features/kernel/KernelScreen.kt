package com.sysora.app.features.kernel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.StatusDot
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.TunableCard
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.optimization.KernelParam
import com.sysora.app.core.optimization.Target
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class KernelViewModel(c: AppContainer) : ViewModel() {
    val features = c.hardware.filterNotNull().mapLatest { c.kernel.features(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Re-read when privileges change, since Shizuku/root reveal far more of /proc/sys. */
    val params = c.privileges.state.map { it.modeLabel }.mapLatest { c.kernel.sysctls() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun KernelScreen() {
    val sys = systemViewModel()
    val vm = containerViewModel { KernelViewModel(it) }
    val tvm = tunablesViewModel(null)
    val hw by sys.hardware.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val features by vm.features.collectAsStateWithLifecycle()
    val params by vm.params.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var writableOnly by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    PlanHost(tvm.runner)

    // Catalog tunables backed by files: sysctls plus supported sysfs nodes, keyed by path.
    val tunableByPath = remember(tunables) { tunables.orEmpty().filter { it.tunable.target is Target.SysFile }.associateBy { (it.tunable.target as Target.SysFile).path } }
    val sysfsParams = remember(tunableByPath) {
        tunableByPath.filterKeys { it.startsWith("/sys/") }.map { (p, i) -> KernelParam(p, p.removePrefix("/sys/"), i.current ?: "", i.tunable.description) }
    }
    val all = remember(params, sysfsParams) { sysfsParams + params.orEmpty() }
    val filtered = remember(all, query, writableOnly, tunableByPath) {
        val q = query.trim().lowercase()
        all.filter { (!writableOnly || it.path in tunableByPath) && (q.isEmpty() || q in it.name.lowercase() || q in it.value.lowercase() || it.description?.lowercase()?.contains(q) == true) }
    }

    SysoraScreen("Kernel") {
        item {
            SectionCard("Kernel", icon = Icons.Rounded.Terminal) {
                val k = hw?.kernel
                InfoRow("Release", k?.release, mono = true)
                InfoRow("Build", k?.version, mono = true)
                InfoRow("Architecture", k?.machine)
                InfoRow("Full version", k?.procVersion, mono = true)
            }
        }
        item {
            SectionCard("Features", icon = Icons.Rounded.CheckCircle, expandable = true, initiallyExpanded = false) {
                features?.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(f.present)
                        Text(f.name, Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(f.detail ?: when (f.present) { true -> "Yes"; false -> "No"; null -> "Unknown" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.6f))
                    }
                } ?: UnavailableNote("Reading…")
            }
        }
        item {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search ${all.size} parameters") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true)
                Row(Modifier.padding(top = 8.dp)) {
                    FilterChip(writableOnly, { writableOnly = !writableOnly }, label = { Text("Supported controls only") }, leadingIcon = { Icon(Icons.Rounded.Tune, null) })
                }
                if (params == null) UnavailableNote("Reading /proc/sys…")
                else if (params!!.size < 50) UnavailableNote("Android limits what apps can read in /proc/sys. Connect Shizuku or root to see every parameter.")
                Text("Only parameters in Sysora's validated catalog can be changed. Everything else is read-only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }
        items(filtered.take(400), key = { it.path }) { p ->
            val t = tunableByPath[p.path]
            if (t != null && expanded == p.path) {
                TunableCard(t.tunable, t.current, t.original, t.lockedReason, true, onApply = { tvm.apply(t.tunable, it) }, onRestore = { tvm.restore(t.tunable) })
            } else {
                Column(Modifier.fillMaxWidth().clickable { expanded = if (expanded == p.path) null else p.path }.padding(vertical = 6.dp, horizontal = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (t != null) Icon(Icons.Rounded.Tune, "Supported control", tint = MaterialTheme.colorScheme.primary)
                    }
                    Text(p.value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (expanded == p.path) 20 else 1, overflow = TextOverflow.Ellipsis)
                    if (expanded == p.path) Text(p.description ?: "No description. Read-only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
        if (filtered.size > 400) item { UnavailableNote("Showing 400 of ${filtered.size}. Refine the search.") }
    }
}
