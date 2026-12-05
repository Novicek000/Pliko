package app.pliko.core.net

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** RFC 1123 / ISO 8601 date helpers shared by WebDAV, cloud APIs and the HTTP server. */
object HttpDates {
    private fun rfc1123() = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("GMT")
    }

    fun format(time: Long): String = rfc1123().format(Date(time))

    fun parse(text: String): Long {
        runCatching { return rfc1123().parse(text)!!.time }
        return parseIso(text)
    }

    /** Parses "2024-05-01T10:20:30Z", "2024-05-01T10:20:30.123Z" and offsets like "+02:00". */
    fun parseIso(text: String): Long {
        val t = text.trim()
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
        )
        // Normalise fractional seconds to exactly 3 digits.
        val normalized = Regex("""\.(\d+)""").replace(t) { m -> "." + m.groupValues[1].padEnd(3, '0').take(3) }
        for (p in patterns) {
            runCatching {
                return SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(normalized)!!.time
            }
        }
        return 0L
    }

    fun formatIso(time: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(time))
}
