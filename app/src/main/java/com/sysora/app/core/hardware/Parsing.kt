package com.sysora.app.core.hardware

object Parsing {
    /** "0-3,6" -> [0,1,2,3,6]; also accepts space-separated "0 1 2". */
    fun cpuList(s: String?): List<Int> {
        if (s.isNullOrBlank()) return emptyList()
        return s.trim().split(',', ' ', '\n').filter { it.isNotBlank() }.flatMap { part ->
            val r = part.split('-')
            val a = r[0].toIntOrNull() ?: return@flatMap emptyList()
            val b = r.getOrNull(1)?.toIntOrNull() ?: a
            (a..b).toList()
        }.distinct().sorted()
    }

    fun longs(s: String?): List<Long> = s?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toLongOrNull() } ?: emptyList()

    fun words(s: String?): List<String> = s?.trim()?.split(Regex("\\s+"))?.filter { it.isNotBlank() } ?: emptyList()

    /** "[mq-deadline] kyber none" -> "mq-deadline"; plain values pass through with whitespace collapsed. */
    fun selected(raw: String?): String? {
        if (raw == null) return null
        Regex("\\[([^\\]]+)]").find(raw)?.let { return it.groupValues[1].trim() }
        return raw.trim().replace(Regex("\\s+"), " ")
    }

    /** "[mq-deadline] kyber none" -> [mq-deadline, kyber, none] */
    fun options(raw: String?): List<String> = words(raw?.replace("[", "")?.replace("]", ""))

    /** Thermal zone value to °C. Most kernels report millidegrees; some report whole degrees or decidegrees. */
    fun thermalCelsius(raw: String?): Float? {
        val v = raw?.trim()?.toLongOrNull() ?: return null
        val c = when {
            kotlin.math.abs(v) >= 1000 -> v / 1000f
            kotlin.math.abs(v) >= 200 -> v / 10f
            else -> v.toFloat()
        }
        return c.takeIf { it > -40f && it < 150f }
    }

    /** Detects the unit of a GPU frequency value: Hz, kHz or MHz. Returns the multiplier to Hz. */
    fun gpuUnitHz(sample: Long?): Long = when {
        sample == null -> 1
        sample >= 10_000_000 -> 1
        sample >= 10_000 -> 1_000
        else -> 1_000_000
    }

    /** /proc/cpuinfo -> processor index to "CPU part" value. */
    fun cpuParts(cpuinfo: String?): Map<Int, Pair<String?, String?>> {
        if (cpuinfo == null) return emptyMap()
        val out = HashMap<Int, Pair<String?, String?>>()
        var cpu = -1; var implementer: String? = null
        for (line in cpuinfo.lines()) {
            val k = line.substringBefore(':').trim(); val v = line.substringAfter(':', "").trim()
            when (k) {
                "processor" -> { cpu = v.toIntOrNull() ?: -1; implementer = null }
                "CPU implementer" -> implementer = v.lowercase()
                "CPU part" -> if (cpu >= 0) out[cpu] = implementer to v.lowercase()
            }
        }
        return out
    }

    fun cpuFeatures(cpuinfo: String?): List<String> =
        cpuinfo?.lines()?.firstOrNull { it.startsWith("Features") }?.substringAfter(':')?.let { words(it) } ?: emptyList()

    private val armParts = mapOf(
        "0xd03" to "Cortex-A53", "0xd04" to "Cortex-A35", "0xd05" to "Cortex-A55", "0xd07" to "Cortex-A57",
        "0xd08" to "Cortex-A72", "0xd09" to "Cortex-A73", "0xd0a" to "Cortex-A75", "0xd0b" to "Cortex-A76",
        "0xd0d" to "Cortex-A77", "0xd41" to "Cortex-A78", "0xd44" to "Cortex-X1", "0xd46" to "Cortex-A510",
        "0xd47" to "Cortex-A710", "0xd48" to "Cortex-X2", "0xd4d" to "Cortex-A715", "0xd4e" to "Cortex-X3",
        "0xd80" to "Cortex-A520", "0xd81" to "Cortex-A720", "0xd82" to "Cortex-X4", "0xd85" to "Cortex-X925",
        "0xd87" to "Cortex-A725", "0xd8e" to "Cortex-A725",
    )

    fun coreName(implementer: String?, part: String?): String? = when {
        part == null -> null
        implementer == "0x41" -> armParts[part] ?: "Arm core $part"
        implementer == "0x51" -> if (part == "0x001") "Qualcomm Oryon" else "Kryo ($part)"
        implementer == "0x53" -> "Samsung Mongoose ($part)"
        else -> "Core $part"
    }

    fun platform(manufacturer: String, model: String, hardware: String): Platform {
        val m = manufacturer.lowercase(); val mo = model.lowercase(); val h = hardware.lowercase()
        return when {
            m.contains("google") || mo.contains("tensor") || h in setOf("gs101", "gs201", "zuma", "zumapro") -> Platform.TENSOR
            m.contains("qti") || m.contains("qualcomm") || mo.startsWith("sm") || h.contains("qcom") -> Platform.SNAPDRAGON
            m.contains("mediatek") || mo.startsWith("mt") || h.startsWith("mt") -> Platform.MEDIATEK
            m.contains("samsung") || mo.startsWith("s5e") || h.contains("exynos") -> Platform.EXYNOS
            else -> Platform.OTHER
        }
    }
}
