package com.sysora.app.features.diagnostics

import android.os.PowerManager
import android.view.Choreographer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

data class BenchResult(
    val cpuSingle: Double,
    val cpuMulti: Double,
    val memoryGbps: Double,
    val latencyAvgMs: Double,
    val latencyP95Ms: Double,
    val frameP95Ms: Double?,
    val jankPercent: Double?,
    val thermalStart: Int?,
    val thermalEnd: Int?,
)

class ThermalAbort(message: String) : Exception(message)

/**
 * Short, bounded measurements (about 7 s in total). Every loop checks for cancellation and the run stops early if
 * Android reports severe thermal status, so it never becomes a stress test.
 */
class BenchmarkRunner(private val power: PowerManager, private val refreshRate: Float) {

    suspend fun run(stage: (String, Float) -> Unit): BenchResult {
        val start = thermal()
        stage("Warming up", 0.02f)
        // Let ART JIT-compile the loops first, or the single-core stage (which runs first) reads low.
        withContext(Dispatchers.Default) { cpuScore(WARMUP_MS) }
        stage("CPU, one core", 0.05f)
        val single = withContext(Dispatchers.Default) { cpuScore(CPU_MS) }
        checkThermal()
        stage("CPU, all cores", 0.25f)
        val cores = Runtime.getRuntime().availableProcessors()
        val multi = coroutineScope { (0 until cores).map { async(Dispatchers.Default) { cpuScore(CPU_MS) } }.awaitAll().sum() }
        checkThermal()
        stage("Memory bandwidth", 0.5f)
        val mem = withContext(Dispatchers.Default) { memoryGbps(MEM_MS) }
        stage("Main thread latency", 0.65f)
        val lat = mainLatency()
        stage("Frame pacing", 0.8f)
        val frames = framePacing(FRAME_MS)
        stage("Done", 1f)
        return BenchResult(single, multi, mem, lat.first, lat.second, frames?.first, frames?.second, start, thermal())
    }

    private fun thermal() = runCatching { power.currentThermalStatus }.getOrNull()

    private fun checkThermal() {
        if ((thermal() ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE) throw ThermalAbort("Stopped: the device reports severe thermal status.")
    }

    companion object {
        const val WARMUP_MS = 500L
        const val CPU_MS = 1500L
        const val MEM_MS = 1000L
        const val FRAME_MS = 2000L
        private const val CHUNK = 200_000

        /** Integer and floating-point mix, scored in millions of iterations per second. */
        suspend fun cpuScore(durationMs: Long): Double = coroutineScope {
            val startNs = System.nanoTime()
            val end = startNs + durationMs * 1_000_000
            var iterations = 0L
            var x = 0x9E3779B97F4A7C15uL.toLong()
            var acc = 0.0
            while (System.nanoTime() < end) {
                ensureActive()
                for (i in 0 until CHUNK) {
                    x = x xor (x shl 13); x = x xor (x ushr 7); x = x xor (x shl 17)
                    acc += (x and 0xFFFF).toDouble() * 1.0000001
                }
                iterations += CHUNK
            }
            if (acc == 42.0) println() // keeps the loop from being optimized away
            iterations / ((System.nanoTime() - startNs) / 1e9) / 1e6 // measured time: the last chunk overruns the deadline
        }

        /**
         * All cores together can't beat one core times the core count, and shouldn't fall below one core.
         * Outside that range the run was disturbed (JIT, other load, emulator host) and its deltas mean nothing.
         */
        fun consistent(single: Double, multi: Double, cores: Int) = multi >= single * 0.9 && multi <= single * cores * 1.15

        /** Middle value (mean of the middle two for an even count); null when empty. */
        fun median(values: List<Double>): Double? {
            if (values.isEmpty()) return null
            val v = values.sorted()
            return if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
        }

        /**
         * Up to 3 undisturbed runs before the latest, all taken with the same number of active changes as the most
         * recent of them, so a single warm or noisy run can't swing the comparison and before/after runs don't mix.
         */
        fun <T> baseline(previous: List<T>, ok: (T) -> Boolean, changes: (T) -> Int): List<T> {
            val good = previous.filter(ok)
            val first = good.firstOrNull() ?: return emptyList()
            return good.takeWhile { changes(it) == changes(first) }.take(3)
        }

        /** Sequential copy bandwidth (read + write) over two 16 MB buffers, in GB/s. */
        suspend fun memoryGbps(durationMs: Long): Double = coroutineScope {
            val size = 16 * 1024 * 1024
            val a = ByteArray(size) { it.toByte() }
            val b = ByteArray(size)
            val startNs = System.nanoTime()
            val end = startNs + durationMs * 1_000_000
            var copies = 0L
            while (System.nanoTime() < end) {
                ensureActive()
                System.arraycopy(a, 0, b, 0, size); System.arraycopy(b, 0, a, 0, size)
                copies += 2
            }
            val seconds = (System.nanoTime() - startNs) / 1e9
            copies * size * 2.0 / seconds / 1e9
        }

        fun p95(values: List<Double>) = values.sorted().let { it[((it.size - 1) * 0.95).toInt()] }
    }

    /** Time from posting to the main thread until it runs, 40 samples. */
    private suspend fun mainLatency(): Pair<Double, Double> {
        val samples = ArrayList<Double>()
        repeat(40) {
            val t = System.nanoTime()
            withContext(Dispatchers.Main) { samples += (System.nanoTime() - t) / 1e6 }
            delay(10)
        }
        return samples.average() to p95(samples)
    }

    /** Frame intervals of Sysora's own UI thread; other apps' frames are not accessible. Returns (p95 ms, jank %). */
    private suspend fun framePacing(durationMs: Long): Pair<Double, Double>? = withContext(Dispatchers.Main) {
        val intervals = ArrayList<Double>()
        suspendCancellableCoroutine { cont ->
            val choreographer = Choreographer.getInstance()
            var last = 0L
            val end = System.nanoTime() + durationMs * 1_000_000
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (last != 0L) intervals += (frameTimeNanos - last) / 1e6
                    last = frameTimeNanos
                    if (System.nanoTime() < end && cont.isActive) choreographer.postFrameCallback(this) else if (cont.isActive) cont.resume(Unit)
                }
            }
            choreographer.postFrameCallback(cb)
            cont.invokeOnCancellation { choreographer.removeFrameCallback(cb) }
        }
        if (intervals.size < 10) return@withContext null
        val vsync = 1000.0 / refreshRate.coerceAtLeast(1f)
        p95(intervals) to intervals.count { it > vsync * 1.5 } * 100.0 / intervals.size
    }
}
