package com.sysora.app.core.monitoring

import com.sysora.app.core.hardware.Parsing

data class CpuTimes(val total: Long, val idle: Long)

object ProcParsers {
    /** /proc/stat -> "cpu", "cpu0", ... to (total, idle+iowait) jiffies. */
    fun procStat(raw: String?): Map<String, CpuTimes> {
        if (raw == null) return emptyMap()
        return raw.lineSequence().filter { it.startsWith("cpu") }.associate { line ->
            val f = line.trim().split(Regex("\\s+"))
            // guest and guest_nice are already included in user/nice.
            val n = f.drop(1).take(8).map { it.toLongOrNull() ?: 0L }
            f[0] to CpuTimes(n.sum(), n.getOrElse(3) { 0 } + n.getOrElse(4) { 0 })
        }
    }

    /** Busy percentage between two samples, null when the counters did not advance. */
    fun usage(prev: CpuTimes?, cur: CpuTimes?): Float? {
        if (prev == null || cur == null) return null
        val dt = cur.total - prev.total
        if (dt <= 0) return null
        return ((1f - (cur.idle - prev.idle).toFloat() / dt) * 100f).coerceIn(0f, 100f)
    }

    /** /proc/meminfo -> key to bytes. */
    fun memInfo(raw: String?): Map<String, Long> {
        if (raw == null) return emptyMap()
        return raw.lineSequence().mapNotNull { line ->
            val key = line.substringBefore(':').trim()
            val num = line.substringAfter(':').trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return@mapNotNull null
            key to if (line.trim().endsWith("kB")) num * 1024 else num
        }.toMap()
    }

    /** zram mm_stat: orig_data_size compr_data_size mem_used_total mem_limit mem_used_max ... (bytes). */
    fun zramMmStat(raw: String?): Triple<Long, Long, Long>? {
        val v = Parsing.longs(raw)
        return if (v.size >= 3) Triple(v[0], v[1], v[2]) else null
    }

    /** PSI file -> (some avg10, full avg10). */
    fun psi(raw: String?): Pair<Float?, Float?>? {
        if (raw == null) return null
        fun avg10(prefix: String) = raw.lineSequence().firstOrNull { it.startsWith(prefix) }
            ?.let { Regex("avg10=([0-9.]+)").find(it)?.groupValues?.get(1)?.toFloatOrNull() }
        return avg10("some") to avg10("full")
    }

    /** /sys/block/X/stat -> (sectors read, sectors written). Sectors are always 512 bytes here. */
    fun blockStat(raw: String?): Pair<Long, Long>? {
        val v = Parsing.longs(raw)
        return if (v.size >= 7) v[2] to v[6] else null
    }
}
