package com.sysora.app.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.optimization.ApplyResult
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.OptimizationEngine
import com.sysora.app.core.optimization.Plan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** Preview → confirm → apply flow shared by every screen that changes the system. */
class PlanRunner(private val engine: OptimizationEngine, private val scope: CoroutineScope) {
    data class State(val plan: Plan? = null, val busy: Boolean = false, val message: String? = null, val version: Int = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun preview(kind: OpKind, title: String, changes: List<Change>) = previewWith { engine.preview(kind, title, changes) }

    fun previewWith(build: suspend () -> Plan) {
        _state.update { it.copy(busy = true) }
        scope.launch {
            val plan = build()
            _state.update {
                if (plan.items.isEmpty()) it.copy(busy = false, message = "Nothing to change.")
                else it.copy(busy = false, plan = plan)
            }
        }
    }

    fun confirm() {
        val plan = _state.value.plan ?: return
        _state.update { it.copy(plan = null, busy = true) }
        scope.launch {
            val r = engine.apply(plan)
            _state.update { it.copy(busy = false, message = describe(r), version = it.version + 1) }
        }
    }

    fun dismiss() = _state.update { it.copy(plan = null) }
    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun notify(message: String) = _state.update { it.copy(message = message, version = it.version + 1) }

    companion object {
        fun describe(r: ApplyResult) = when (r) {
            is ApplyResult.Success -> when {
                r.applied == 0 -> "No changes needed."
                else -> "Applied and verified ${r.applied} change${if (r.applied == 1) "" else "s"}."
            }
            is ApplyResult.Failure -> buildString {
                append("Failed: ").append(r.message)
                if (r.applied > 0) append(" Rolled back ${r.rolledBack} of ${r.applied}.")
                if (r.rollbackFailed > 0) append(" ${r.rollbackFailed} could not be rolled back; see History.")
            }
        }
    }
}

/** Shows the confirmation dialog for a pending plan and reports results through the shared snackbar. */
@Composable
fun PlanHost(runner: PlanRunner) {
    val state by runner.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state.message) {
        state.message?.let {
            haptics.performHapticFeedback(if (it.startsWith("Failed")) HapticFeedbackType.Reject else HapticFeedbackType.Confirm)
            runner.consumeMessage()
            snackbar.showSnackbar(it)
        }
    }
    state.plan?.let { PlanDialog(it, onConfirm = runner::confirm, onDismiss = runner::dismiss) }
}

@Composable
fun PlanDialog(plan: Plan, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val n = plan.applicable.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(plan.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (n > 0) "Review before applying. Each value is verified after writing; if any step fails, the whole batch is rolled back."
                    else "None of these changes can be applied.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(plan.items, key = { it.change.target.key }) { item ->
                        val t = item.change.tunable
                        fun show(v: String?) = t?.display(v) ?: v ?: "—"
                        Column {
                            Text(item.change.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            when {
                                item.error != null -> Text(item.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                item.unchanged -> Text("Already ${show(item.current)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                                else -> Text("${show(item.current)}  →  ${show(item.change.value)}", style = MaterialTheme.typography.bodySmall.merge(Numeric), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = n > 0) { Text(if (n > 0) "Apply $n" else "Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
