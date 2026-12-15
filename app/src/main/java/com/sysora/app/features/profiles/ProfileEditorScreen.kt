package com.sysora.app.features.profiles

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.design.LocalNavigator
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.TunablesViewModel
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.ValuePicker
import com.sysora.app.core.optimization.ProfileEntry

/** Edits which catalog parameters a custom profile sets, and to what. Values are constrained to what this device supports. */
@Composable
fun ProfileEditorScreen(id: Long?) {
    val vm = profilesViewModel()
    val tunables by vm.tunables.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    var name by remember { mutableStateOf("Custom") }
    val values = remember { mutableStateMapOf<String, String>() }
    val included = remember { mutableStateMapOf<String, Boolean>() }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(id, tunables) {
        if (loaded || tunables.isEmpty()) return@LaunchedEffect
        val current = vm.currentValues()
        tunables.forEach { t -> current[t.key]?.takeIf { it != "null" }?.let { values[t.key] = it } }
        id?.let { vm.load(it) }?.let { p ->
            name = p.name
            p.entries.forEach { e -> values[e.key] = e.value; included[e.key] = true }
        }
        loaded = true
    }

    SysoraScreen(if (id == null) "New profile" else "Edit profile") {
        item {
            Column {
                OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                Button(
                    onClick = { vm.save(id, name, tunables.filter { included[it.key] == true }.mapNotNull { t -> values[t.key]?.let { ProfileEntry(t.key, it) } }) { nav.back() } },
                    enabled = included.values.any { it },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("Save profile") }
                Text("Values start at the current setting. Tick a parameter to include it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (tunables.isEmpty()) item { UnavailableNote("No tunable parameters detected.") }
        items(tunables, key = { it.key }) { t ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(included[t.key] == true, { included[t.key] = it }, enabled = values[t.key] != null)
                        Column(Modifier.weight(1f)) {
                            Text(TunablesViewModel.label(t), style = MaterialTheme.typography.titleSmall)
                            Text(t.display(values[t.key]), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (included[t.key] == true) ValuePicker(t, values[t.key], true) { values[t.key] = it }
                }
            }
        }
    }
}
