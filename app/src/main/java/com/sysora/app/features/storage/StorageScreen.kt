package com.sysora.app.features.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.UsageBar
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunableItems
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.optimization.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Measured storage breakdown from StorageStatsManager. "Other" is the computed remainder and labeled as such. */
data class StorageBreakdown(val apps: Long, val images: Long, val video: Long, val audio: Long, val totalUsed: Long) {
    val other get() = (totalUsed - apps - images - video - audio).coerceAtLeast(0)
}

class StorageViewModel(private val c: AppContainer, private val context: Context) : ViewModel() {
    private val refresh = MutableStateFlow(0)
    val usageAccess = MutableStateFlow(c.apps.hasUsageAccess())

    val breakdown = refresh.map {
        usageAccess.value = c.apps.hasUsageAccess()
        if (!usageAccess.value) return@map null
        runCatching {
            val ssm = context.getSystemService(StorageStatsManager::class.java)
            val user = Process.myUserHandle()
            val app = ssm.queryStatsForUser(StorageManager.UUID_DEFAULT, user)
            val ext = ssm.queryExternalStatsForUser(StorageManager.UUID_DEFAULT, user)
            val total = ssm.getTotalBytes(StorageManager.UUID_DEFAULT) - ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
            StorageBreakdown(app.appBytes + app.dataBytes, ext.imageBytes, ext.videoBytes, ext.audioBytes, total)
        }.getOrNull()
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun grantUsageAccess() = viewModelScope.launch {
        if (!c.apps.grantUsageAccess()) context.startActivity(c.apps.usageAccessIntent().addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        refresh.value++
    }

    fun reload() { refresh.value++ }
}

@Composable
fun StorageScreen() {
    val sys = systemViewModel()
    val tvm = tunablesViewModel(Category.STORAGE)
    val context = LocalContext.current
    val vm = containerViewModel { StorageViewModel(it, context.applicationContext) }
    val state by sys.monitor.collectAsStateWithLifecycle()
    val hw by sys.hardware.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val breakdown by vm.breakdown.collectAsStateWithLifecycle()
    val access by vm.usageAccess.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val s = state?.snapshot
    PlanHost(tvm.runner)
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { vm.reload(); onPauseOrDispose { } }

    SysoraScreen("Storage") {
        item {
            SectionCard("Internal storage", icon = Icons.Rounded.Storage) {
                val st = s?.storage
                if (st == null) { UnavailableNote("Storage statistics unavailable."); return@SectionCard }
                Row {
                    Metric("Used", Format.bytes(st.used), Modifier.weight(1f), emphasis = true)
                    Metric("Free", Format.bytes(st.free), Modifier.weight(1f), emphasis = true)
                }
                UsageBar(st.used.toFloat() / st.total)
                InfoRow("Capacity", Format.bytes(st.total))
                InfoRow("Filesystem (/data)", st.filesystem)
            }
        }
        item {
            SectionCard("Analysis", icon = Icons.Rounded.PieChart) {
                val b = breakdown
                if (!access) {
                    UnavailableNote("Storage analysis needs usage access, which Android requires for per-app sizes.")
                    OutlinedButton(onClick = vm::grantUsageAccess) { Text("Grant usage access") }
                } else if (b == null) UnavailableNote("Storage statistics are not available.")
                else {
                    listOf("Apps and app data" to b.apps, "Images" to b.images, "Video" to b.video, "Audio" to b.audio, "Other (system and files, computed)" to b.other).forEach { (label, bytes) ->
                        InfoRow(label, Format.bytes(bytes))
                        UsageBar(if (b.totalUsed > 0) bytes.toFloat() / b.totalUsed else null, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
        }
        item {
            SectionCard("Disk activity", icon = Icons.Rounded.SdStorage) {
                if (s != null && s.diskReadBps == null && hw?.blockDevices.isNullOrEmpty()) UnavailableNote("Block device statistics are not readable at this privilege level.")
                Row {
                    Metric("Read", Format.rate(s?.diskReadBps), Modifier.weight(1f))
                    Metric("Write", Format.rate(s?.diskWriteBps), Modifier.weight(1f))
                }
                LineGraph(state?.history?.get("dr").orEmpty(), secondary = state?.history?.get("dw").orEmpty(), description = "Disk read and write history")
                hw?.blockDevices?.forEach { d ->
                    InfoRow(d.name, listOfNotNull(d.sizeBytes?.let { Format.bytes(it) }, d.schedulers.takeIf { it.isNotEmpty() }?.joinToString("/")).joinToString(" · "))
                }
            }
        }
        tunableItems(tunables, tvm, settings.advancedMode, "No I/O scheduler or read-ahead controls are readable at this privilege level.")
    }
}
