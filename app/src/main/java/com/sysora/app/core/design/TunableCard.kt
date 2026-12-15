package com.sysora.app.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.Tunable
import com.sysora.app.core.optimization.sameValue
import kotlin.math.roundToLong

/**
 * Control for one catalog parameter. Shows current and original values; nothing is written here,
 * [onApply] starts the engine's preview/confirm flow.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TunableCard(
    tunable: Tunable,
    current: String?,
    original: String?,
    lockedReason: String?,
    showPath: Boolean,
    showLockReason: Boolean = true,
    onApply: (String) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var selection by remember(tunable.key, current) { mutableStateOf(current) }
    val enabled = lockedReason == null && current != null
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tunable.title, style = MaterialTheme.typography.titleSmall)
                    Text(tunable.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                if (lockedReason != null) { Icon(Icons.Rounded.Lock, "Locked", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline); Spacer(Modifier.width(6.dp)) }
                Text(tunable.display(current), style = MaterialTheme.typography.titleMedium.merge(Numeric), color = MaterialTheme.colorScheme.primary)
            }
            if (showPath) Text(tunable.key.substringAfter(':'), style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.outline)

            if (current == null) {
                UnavailableNote("Current value cannot be read at this privilege level.")
                return@Column
            }

            // Locked: show the value only. Disabled pickers and buttons are noise when nothing can be changed.
            if (lockedReason != null) {
                if (showLockReason) Text(lockedReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (original != null && !sameValue(original, current))
                    Text("Original: ${tunable.display(original)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                return@Column
            }

            ValuePicker(tunable, selection, enabled) { selection = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (original != null && !sameValue(original, current)) {
                    Text("Original: ${tunable.display(original)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    OutlinedButton(onClick = onRestore) {
                        Icon(Icons.Rounded.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Restore")
                    }
                } else Spacer(Modifier.weight(1f))
                Button(
                    onClick = { selection?.let(onApply) },
                    enabled = enabled && selection != null && !sameValue(selection!!, current),
                ) { Text("Apply") }
            }
        }
    }
}

/** Chips for short option lists, a stepped slider otherwise. Emits haptic ticks on each step. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ValuePicker(tunable: Tunable, selection: String?, enabled: Boolean, onSelect: (String) -> Unit) {
    val haptics = LocalHapticFeedback.current
    when (val c = tunable.constraint) {
        is Constraint.Choice -> {
            val idx = c.options.indexOfFirst { selection != null && sameValue(it, selection!!) }
            if (c.options.size <= 6) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    c.options.forEach { o ->
                        FilterChip(
                            selected = selection != null && sameValue(o, selection!!),
                            onClick = { onSelect(o); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
                            label = { Text(tunable.display(o)) },
                            enabled = enabled,
                        )
                    }
                }
            } else {
                val i = if (idx >= 0) idx else 0
                Slider(
                    value = i.toFloat(),
                    onValueChange = { v ->
                        val n = v.toInt().coerceIn(0, c.options.lastIndex)
                        if (n != i) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        onSelect(c.options[n])
                    },
                    valueRange = 0f..c.options.lastIndex.toFloat(),
                    steps = (c.options.size - 2).coerceAtLeast(0),
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = "${tunable.title}: ${tunable.display(selection)}" },
                )
                Text("Selected: ${tunable.display(selection)}", style = MaterialTheme.typography.bodySmall.merge(Numeric))
            }
        }
        is Constraint.Range -> {
            val v = selection?.toLongOrNull() ?: c.min
            val count = (c.max - c.min) / c.step
            Slider(
                value = v.toFloat(),
                onValueChange = { f ->
                    val snapped = (c.min + ((f - c.min) / c.step).roundToLong() * c.step).coerceIn(c.min, c.max)
                    if (snapped != v) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    onSelect(snapped.toString())
                },
                valueRange = c.min.toFloat()..c.max.toFloat(),
                steps = if (count in 2..50) (count - 1).toInt() else 0,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "${tunable.title}: $v" },
            )
            Text("Selected: ${selection ?: "—"}  (range ${c.min}–${c.max})", style = MaterialTheme.typography.bodySmall.merge(Numeric))
        }
    }

}
