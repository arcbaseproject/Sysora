package com.sysora.app.features.profiles

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.design.Numeric
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.TunablesViewModel
import com.sysora.app.core.design.UnavailableNote

@Composable
fun CompareScreen() {
    val vm = profilesViewModel()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val tunables by vm.tunables.collectAsStateWithLifecycle()
    var a by rememberSaveable { mutableStateOf("performance") }
    var b by rememberSaveable { mutableStateOf("battery") }
    val current by produceState<Map<String, String?>>(emptyMap(), tunables) { value = vm.currentValues() }
    val pa = profiles.firstOrNull { it.id == a }
    val pb = profiles.firstOrNull { it.id == b }
    val keys = (pa?.entries.orEmpty() + pb?.entries.orEmpty()).map { it.key }.distinct()
    val byKey = tunables.associateBy { it.key }

    SysoraScreen("Compare profiles") {
        item {
            Column {
                Text("First", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profiles.forEach { p -> FilterChip(a == p.id, { a = p.id }, label = { Text(p.name) }) }
                }
                Text("Second", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profiles.forEach { p -> FilterChip(b == p.id, { b = p.id }, label = { Text(p.name) }) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth()) {
                Text("Parameter", Modifier.weight(1.4f), fontWeight = FontWeight.SemiBold)
                Text("Now", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(pa?.name ?: "—", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pb?.name ?: "—", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider(Modifier.padding(top = 6.dp))
        }
        if (keys.isEmpty()) item { UnavailableNote("Neither profile sets any parameter on this device.") }
        items(keys, key = { it }) { k ->
            val t = byKey[k]
            fun show(v: String?) = if (v == null) "—" else t?.display(v) ?: v
            val va = pa?.entries?.firstOrNull { it.key == k }?.value
            val vb = pb?.entries?.firstOrNull { it.key == k }?.value
            Row(Modifier.fillMaxWidth()) {
                Text(t?.let { TunablesViewModel.label(it) } ?: "$k (unsupported)", Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall)
                Text(show(current[k]), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.merge(Numeric))
                Text(show(va), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.merge(Numeric), color = if (va != vb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Text(show(vb), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.merge(Numeric), color = if (va != vb) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
