package com.sysora.app.features.diagnostics

import android.content.Context
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.database.BenchmarkEntity
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LocalSnackbar
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.hardware.Parsing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RunState(val running: Boolean = false, val stage: String = "", val progress: Float = 0f, val error: String? = null)

class DiagnosticsViewModel(private val c: AppContainer, context: Context, private val refresh: Float) : ViewModel() {
    private val power = context.getSystemService(PowerManager::class.java)
    private val _run = MutableStateFlow(RunState())
    val run = _run.asStateFlow()
    private var job: Job? = null
    val results = c.db.benchmarks().observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Thermal zone temperatures, polled every 3 s only while visible. */
    val zones = flow {
        while (true) {
            val hw = c.hardware.value
            val v = c.fs.read(hw?.thermalZones?.map { it.tempPath }.orEmpty())
            emit(hw?.thermalZones?.map { it.type to Parsing.thermalCelsius(v[it.tempPath]) }.orEmpty())
            delay(3_000)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    fun start() {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _run.value = RunState(running = true)
            try {
                val r = BenchmarkRunner(power, refresh).run { stage, p -> _run.value = RunState(true, stage, p) }
                c.db.benchmarks().insert(BenchmarkEntity(0, System.currentTimeMillis(), r.cpuSingle, r.cpuMulti, r.memoryGbps, r.latencyAvgMs, r.latencyP95Ms,
                    r.frameP95Ms, r.jankPercent, r.thermalStart, r.thermalEnd, c.backups.all().size))
                _run.value = RunState()
            } catch (e: ThermalAbort) {
                _run.value = RunState(error = e.message)
            } catch (e: CancellationException) {
                _run.value = RunState(error = "Cancelled.")
                throw e
            }
        }
    }

    fun cancel() { job?.cancel(); _run.value = RunState(error = "Cancelled.") }

    suspend fun report() = DiagnosticReport.build(c)

    fun thermalStatus() = power.currentThermalStatus
    fun headroom() = power.getThermalHeadroom(10).takeIf { !it.isNaN() }
}

private fun thermalLabel(s: Int?) = when (s) {
    PowerManager.THERMAL_STATUS_NONE -> "None"
    PowerManager.THERMAL_STATUS_LIGHT -> "Light"
    PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
    PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
    PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
    PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
    PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
    else -> null
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DiagnosticsScreen() {
    val sys = systemViewModel()
    val context = LocalContext.current
    val refreshRate = androidx.compose.ui.platform.LocalView.current.display?.refreshRate ?: 60f
    val vm = containerViewModel { DiagnosticsViewModel(it, context.applicationContext, refreshRate) }
    val run by vm.run.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val zones by vm.zones.collectAsStateWithLifecycle()
    val state by sys.monitor.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(vm.report().toByteArray()) } }.isSuccess }
            snackbar.showSnackbar(if (ok) "Report exported." else "Failed: could not write the report.")
        }
    }
    val s = state?.snapshot

    SysoraScreen("Diagnostics") {
        item {
            SectionCard("Benchmark", icon = Icons.Rounded.Speed, subtitle = "About 7 seconds. Bounded and cancellable.") {
                Text("Measures CPU throughput, memory bandwidth, main-thread latency and Sysora's own frame pacing. Compare runs before and after a change; results vary a few percent between runs.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (run.running) {
                    Text(run.stage, style = MaterialTheme.typography.labelLarge)
                    LinearWavyProgressIndicator(progress = { run.progress })
                    OutlinedButton(onClick = vm::cancel) { Text("Cancel") }
                } else {
                    Button(onClick = vm::start) { Text("Run benchmark") }
                    run.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (results.isNotEmpty()) item {
            val cores = Runtime.getRuntime().availableProcessors()
            fun ok(b: BenchmarkEntity) = BenchmarkRunner.consistent(b.cpuSingle, b.cpuMulti, cores)
            BenchmarkCard(results[0], BenchmarkRunner.baseline(results.drop(1), ::ok) { it.appliedChanges }, ok(results[0]))
        }
        item {
            SectionCard("Thermal", icon = Icons.Rounded.Thermostat) {
                InfoRow("Android thermal status", thermalLabel(s?.thermalStatus ?: vm.thermalStatus()))
                InfoRow("Thermal headroom (10 s forecast)", vm.headroom()?.let { "${(it * 100).toInt()}% of throttling threshold" })
                val z = zones
                if (z == null) UnavailableNote("Reading…")
                else if (z.isEmpty() || z.all { it.second == null }) UnavailableNote("Thermal zones are not readable at this privilege level.")
                else z.filter { it.second != null }.forEach { (type, c) -> InfoRow(type, Format.temp(c, settings.fahrenheit)) }
            }
        }
        item {
            SectionCard("Memory pressure", icon = Icons.Rounded.Warning) {
                val p = s?.psi
                if (p == null) UnavailableNote("Pressure stall information is unavailable at this privilege level.")
                else {
                    InfoRow("Memory (some / full, 10 s)", "${Format.percent(p.memSome, 2)} / ${Format.percent(p.memFull, 2)}")
                    InfoRow("CPU (some, 10 s)", Format.percent(p.cpuSome, 2))
                    InfoRow("I/O (some / full, 10 s)", "${Format.percent(p.ioSome, 2)} / ${Format.percent(p.ioFull, 2)}")
                    Text("Percent of time tasks were stalled waiting for the resource. Sustained memory \"full\" above a few percent means real memory pressure.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            SectionCard("Report", icon = Icons.Rounded.Description) {
                Text("Exports device, kernel, hardware, current readings, active changes, operation history and benchmarks as JSON. No account or personal data is included.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { exporter.launch("sysora-report.json") }) { Text("Export report") }
            }
        }
        if (results.size > 2) {
            item { Text("Earlier runs", style = MaterialTheme.typography.titleSmall) }
            items(results.drop(2), key = { it.id }) { r ->
                InfoRow(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(r.timestamp),
                    "CPU ${Format.decimal(r.cpuSingle, 0)}/${Format.decimal(r.cpuMulti, 0)} · ${Format.decimal(r.memoryGbps, 1)} GB/s")
            }
        }
    }
}

@Composable
private fun BenchmarkCard(latest: BenchmarkEntity, baseline: List<BenchmarkEntity>, consistent: Boolean) {
    val base = if (consistent) baseline else emptyList() // never compare a disturbed run
    fun median(f: (BenchmarkEntity) -> Double) = BenchmarkRunner.median(base.map(f))
    fun delta(a: Double, b: Double?) = if (b == null) "" else "  (${Format.signedPercentDelta(b, a)})"
    SectionCard("Latest result", subtitle = java.text.DateFormat.getDateTimeInstance().format(latest.timestamp) + if (latest.appliedChanges > 0) " · ${latest.appliedChanges} active change(s)" else " · device defaults") {
        InfoRow("CPU single core", "${Format.decimal(latest.cpuSingle, 0)} M iter/s${delta(latest.cpuSingle, median { it.cpuSingle })}")
        InfoRow("CPU all cores", "${Format.decimal(latest.cpuMulti, 0)} M iter/s${delta(latest.cpuMulti, median { it.cpuMulti })}")
        InfoRow("Memory copy", "${Format.decimal(latest.memoryGbps, 2)} GB/s${delta(latest.memoryGbps, median { it.memoryGbps })}")
        InfoRow("Main thread latency", "avg ${Format.decimal(latest.latencyAvgMs)} ms · p95 ${Format.decimal(latest.latencyP95Ms)} ms")
        InfoRow("Frame pacing (Sysora UI)", latest.frameP95Ms?.let { "p95 ${Format.decimal(it, 1)} ms · ${Format.decimal(latest.jankPercent, 1)}% late" })
        InfoRow("Thermal status", "${thermalLabel(latest.thermalStart) ?: "?"} → ${thermalLabel(latest.thermalEnd) ?: "?"}")
        if (!consistent) UnavailableNote("This run was disturbed: the all-core score doesn't fit the single-core score. Close other apps and run again. It isn't used for comparisons.")
        if (base.isNotEmpty()) Text((if (base.size == 1) "Percentages compare with the last undisturbed run" else "Percentages compare with the median of the last ${base.size} undisturbed runs") +
            (if (base[0].appliedChanges != latest.appliedChanges) " (${base[0].appliedChanges} active change(s) then)." else ".") +
            (if (base.size < 3) " Run it 3 times before a change for a steadier baseline." else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
