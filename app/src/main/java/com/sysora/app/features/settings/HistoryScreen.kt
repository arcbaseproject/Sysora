package com.sysora.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.PlanRunner
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.optimization.OpKind
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat

class HistoryViewModel(private val c: AppContainer) : ViewModel() {
    val runner = PlanRunner(c.engine, viewModelScope)
    val ops = c.db.operations().observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun undo(batch: String) = runner.previewWith { c.engine.undoBatchPlan(batch) }
    fun clear() = viewModelScope.launch { c.db.operations().clear() }
}

@Composable
fun HistoryScreen() {
    val vm = containerViewModel { HistoryViewModel(it) }
    val ops by vm.ops.collectAsStateWithLifecycle()
    PlanHost(vm.runner)
    val batches = ops.orEmpty().groupBy { it.batchId }.entries.toList()
    val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)

    SysoraScreen("Operation history", actions = { IconButton(onClick = vm::clear, enabled = !ops.isNullOrEmpty()) { Icon(Icons.Rounded.DeleteSweep, "Clear history") } }) {
        if (ops?.isEmpty() == true) item { UnavailableNote("No operations yet. Every change Sysora makes is recorded here.") }
        items(batches, key = { it.key }) { (batch, list) ->
            val first = list.last()
            val undoable = list.any { it.success && it.oldValue != null && it.kind in setOf(OpKind.CHANGE.name, OpKind.PROFILE.name, OpKind.PACKAGE.name) } &&
                list.none { it.kind == OpKind.ROLLBACK.name }
            SectionCard(
                title = first.kind.lowercase().replaceFirstChar { it.uppercase() },
                subtitle = fmt.format(first.timestamp),
                trailing = if (undoable) ({ TextButton(onClick = { vm.undo(batch) }) { Text("Undo") } }) else null,
            ) {
                list.asReversed().forEach { op ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(if (op.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, if (op.success) "Succeeded" else "Failed",
                            tint = if (op.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Column(Modifier.weight(1f).let { it }) {
                            Text(op.label, style = MaterialTheme.typography.bodyMedium)
                            if (op.oldValue != null || op.newValue != null) Text("${op.oldValue ?: "—"} → ${op.newValue ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(op.message, style = MaterialTheme.typography.bodySmall, color = if (op.success) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
