package com.sysora.app.core.design

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sysora.app.AppContainer
import com.sysora.app.core.common.AppSettings
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.Tunable
import com.sysora.app.core.privileges.BackendSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Creates a ViewModel from the app container without a DI framework. */
@Composable
inline fun <reified VM : ViewModel> containerViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val c = LocalContainer.current
    return viewModel(key = key) { create(c) }
}

data class TunableItem(val tunable: Tunable, val current: String?, val original: String?, val lockedReason: String?)

/** Current values, originals and lock state for the catalog tunables of one category. */
class TunablesViewModel(private val c: AppContainer, private val category: Category?) : ViewModel() {
    val runner = PlanRunner(c.engine, viewModelScope)

    val items: StateFlow<List<TunableItem>?> = combine(
        c.tunables, c.privileges.state, c.settings.settings, c.backups.originals,
        runner.state.map { it.version }.distinctUntilChanged(),
    ) { tunables, priv, settings, originals, _ ->
        val list = tunables.filter { category == null || it.category == category }
        val values = c.access.readAll(list.map { it.target })
        val orig = originals.associate { it.key to it.value }
        list.map { t -> TunableItem(t, values[t.key], orig[t.key], lockReason(t, priv.has(t.target.capability), settings)) }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun lockReason(t: Tunable, privileged: Boolean, s: AppSettings) = when {
        !privileged -> BackendSelector.missingMessage(t.target.capability)
        t.advanced && !s.advancedMode -> "Turn on Advanced mode in Settings to change this parameter."
        else -> null
    }

    fun apply(t: Tunable, value: String) = runner.preview(OpKind.CHANGE, "Change ${t.title}", listOf(Change(t.target, value, label(t), t.constraint, t)))

    fun restore(t: Tunable) = runner.previewWith { c.engine.restorePlan(setOf(t.key)) }

    companion object {
        fun label(t: Tunable) = (t.group?.let { "$it · " } ?: "") + t.title
    }
}

@Composable
fun tunablesViewModel(category: Category?) = containerViewModel("tunables-$category") { TunablesViewModel(it, category) }

/** Emits tunable cards grouped by their group label. Shows a note when the category has nothing writable on this device. */
fun LazyListScope.tunableItems(items: List<TunableItem>?, vm: TunablesViewModel, showPaths: Boolean, emptyText: String) {
    item(key = "tunables-header") { SectionHeader("Tuning") }
    if (items == null) return
    if (items.isEmpty()) {
        item(key = "tunables-empty") { UnavailableNote(emptyText) }
        return
    }
    // Same reason on every card (usually "needs root"): say it once, with a way to fix it.
    val shared = items.map { it.lockedReason }.distinct().singleOrNull()
    if (shared != null) item(key = "tunables-access") { AccessBanner(shared) }
    items.groupBy { it.tunable.group }.forEach { (group, list) ->
        if (group != null) item(key = "group-$group") { androidx.compose.material3.Text(group, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
        items(list, key = { it.tunable.key }) { i ->
            TunableCard(i.tunable, i.current, i.original, i.lockedReason, showPaths, showLockReason = shared == null, onApply = { vm.apply(i.tunable, it) }, onRestore = { vm.restore(i.tunable) })
        }
    }
}
