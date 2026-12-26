package app.pliko.util

import android.content.Context
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.SizeFormat
import app.pliko.core.progress.Eta
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Format {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    @Volatile
    private var app: Context? = null

    /**
     * Locale of the app texts (not of the device), so a Polish UI shows
     * "5 grudnia" and "1,2 GB" even when the phone itself is set to another language.
     */
    val locale: Locale
        get() = app?.resources?.configuration?.locales?.get(0) ?: Locale.getDefault()

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** "2 min 10 s" for a remaining time (rounded by [app.pliko.core.progress.Eta.parts]). */
    fun duration(context: Context, ms: Long): String {
        val (h, m, s) = Eta.parts(ms)
        return when {
            h > 0 -> context.getString(R.string.eta_h_m, h.toInt(), m.toInt())
            m > 0 && s > 0 -> context.getString(R.string.eta_m_s, m.toInt(), s.toInt())
            m > 0 -> context.getString(R.string.eta_m, m.toInt())
            else -> context.getString(R.string.eta_s, s.toInt())
        }
    }

    /** "Zostało 2 min 10 s", or null while the time is not known yet. */
    fun remaining(context: Context, ms: Long?): String? = ms?.let { context.getString(R.string.eta_left, duration(context, it)) }

    /** "5 grudnia" in Polish (as in the original app), the locale's own day+month order elsewhere. */
    private fun dayMonthPattern(locale: Locale, withYear: Boolean): String =
        if (locale.language == "pl") (if (withYear) "d MMMM yyyy" else "d MMMM")
        else android.text.format.DateFormat.getBestDateTimePattern(locale, if (withYear) "yyyyMMMMd" else "MMMMd")

    /** "28,4 MB"; "–" for an unknown (negative) size. */
    fun size(bytes: Long): String = if (bytes < 0) "–" else SizeFormat.format(bytes, locale)

    /** "Wypakowano 350 MB z 11,99 GB", without the second part when [total] is unknown (0). */
    fun extracted(context: Context, done: Long, total: Long): String {
        val d = SizeFormat.counter(done, locale)
        return if (total > 0) context.getString(R.string.extracted_of, d, SizeFormat.counter(total, locale))
        else context.getString(R.string.extracted_so_far, d)
    }

    /** "5 grudnia" for this year, "3 czerwca 2025" otherwise – like the original app. */
    fun date(millis: Long, locale: Locale = this.locale): String {
        val d = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val pattern = dayMonthPattern(locale, withYear = d.year != LocalDate.now(zone).year)
        return DateTimeFormatter.ofPattern(pattern, locale).format(d)
    }

    fun dateTime(millis: Long, locale: Locale = this.locale): String =
        DateTimeFormatter.ofPattern(dayMonthPattern(locale, withYear = true) + ", HH:mm", locale).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun time(millis: Long, locale: Locale = this.locale): String =
        DateTimeFormatter.ofPattern("HH:mm", locale).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun items(context: Context, count: Int): String =
        context.resources.getQuantityString(R.plurals.items_count, count, count)

    /** "1 dzień", "7 dni" (value next to "Usuwaj z kosza na stałe po"). */
    fun days(context: Context, n: Int): String = context.resources.getQuantityString(R.plurals.days_value, n, n)

    /** "po 1 dniu", "po 30 dniach" (the part after "po"). */
    fun afterDays(context: Context, n: Int): String = context.resources.getQuantityString(R.plurals.days_after, n, n)

    /** "1 dzień", "30 dni" (how long something lasts). */
    fun duringDays(context: Context, n: Int): String = context.resources.getQuantityString(R.plurals.days_during, n, n)

    /** Second line of a list row: "3 elementy | 3 czerwca 2025" or "28,4 MB | 5 grudnia". */
    fun subtitle(context: Context, e: FileEntry): String {
        val first = if (e.isDirectory) {
            if (e.childCount >= 0) items(context, e.childCount) else ""
        } else if (e.size < 0) "" else size(e.size)
        val second = date(e.lastModified)
        return if (first.isEmpty()) second else "$first  |  $second"
    }

    fun relative(context: Context, millis: Long, now: Long = System.currentTimeMillis()): String {
        val diffMin = ((now - millis) / 60_000).toInt()
        return when {
            diffMin < 1 -> context.getString(R.string.just_now)
            diffMin < 60 -> context.getString(R.string.minutes_ago, diffMin)
            diffMin < 24 * 60 && sameDay(millis, now) -> context.getString(R.string.hours_ago, diffMin / 60)
            else -> time(millis)
        }
    }

    fun dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun sameDay(a: Long, b: Long) = dayOf(a) == dayOf(b)

    fun dayHeader(context: Context, day: LocalDate): String {
        val today = LocalDate.now(zone)
        return when (day) {
            today -> context.getString(R.string.today)
            today.minusDays(1) -> context.getString(R.string.yesterday)
            else -> {
                val pattern = dayMonthPattern(locale, withYear = day.year != today.year)
                DateTimeFormatter.ofPattern(pattern, locale).format(day)
            }
        }
    }
}
