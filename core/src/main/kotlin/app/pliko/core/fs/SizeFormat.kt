package app.pliko.core.fs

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
}
