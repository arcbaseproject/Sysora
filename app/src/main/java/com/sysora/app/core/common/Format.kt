package com.sysora.app.core.common

import java.util.Locale
import kotlin.math.abs

/** Formatting helpers. Every function accepts null and renders it as "—" so missing data never becomes a fake zero. */
object Format {
    const val NA = "—"

    fun bytes(value: Long?): String {
        if (value == null || value < 0) return NA
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = value.toDouble()
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (i == 0) "$value B" else String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
    }

    fun rate(bytesPerSec: Long?): String = if (bytesPerSec == null) NA else bytes(bytesPerSec) + "/s"

    fun khz(value: Long?): String = when {
        value == null -> NA
        value >= 1_000_000 -> String.format(Locale.US, "%.2f GHz", value / 1_000_000.0)
        value >= 1000 -> "${value / 1000} MHz"
        else -> "$value kHz"
    }

    fun hz(value: Long?): String = if (value == null) NA else khz(value / 1000)

    fun percent(value: Float?, decimals: Int = 0): String =
        if (value == null || value.isNaN()) NA else String.format(Locale.US, "%.${decimals}f%%", value)

    fun temp(celsius: Float?, fahrenheit: Boolean): String = when {
        celsius == null -> NA
        fahrenheit -> String.format(Locale.US, "%.1f °F", celsius * 9 / 5 + 32)
        else -> String.format(Locale.US, "%.1f °C", celsius)
    }

    fun duration(ms: Long?): String {
        if (ms == null) return NA
        val s = ms / 1000
        val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60
        return when {
            d > 0 -> "${d}d ${h}h ${m}m"
            h > 0 -> "${h}h ${m}m"
            else -> "${m}m ${s % 60}s"
        }
    }

    fun signedPercentDelta(before: Double, after: Double): String {
        if (before == 0.0) return NA
        val d = (after - before) / before * 100
        return String.format(Locale.US, "%s%.1f%%", if (d >= 0) "+" else "−", abs(d))
    }

    fun decimal(v: Double?, decimals: Int = 2): String =
        if (v == null) NA else String.format(Locale.US, "%.${decimals}f", v)
}
