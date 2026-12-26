package app.pliko.core.fs

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

object SizeFormat {
    private val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")

    /** 1000-based like Android Settings and the original app ("140 GB | 256 GB"). */
    fun format(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes < 1000) return "$bytes B"
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1000 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        val pattern = if (value >= 100) "0" else "0.#"
        val df = DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale))
        return "${df.format(value)} ${units[unit]}"
    }

    /** For a running counter: a fixed number of decimals, so "8,50 GB" does not shrink to "8,5 GB" on the way. */
    fun counter(bytes: Long, locale: Locale = Locale.getDefault()): String {
        var value = bytes.coerceAtLeast(0).toDouble()
        var unit = 0
        while (value >= 1000 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        val pattern = when {
            unit >= 3 -> "0.00"
            unit == 2 && value < 100 -> "0.0"
            else -> "0"
        }
        // Rounded down: 999,96 MB must not read "1000 MB", nor the end be shown before it is reached.
        val df = DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale)).apply { roundingMode = RoundingMode.DOWN }
        return "${df.format(value)} ${units[unit]}"
    }
}
