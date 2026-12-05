package app.pliko.util

import android.content.Context
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.SizeFormat
import app.pliko.core.text.Plural
import app.pliko.core.text.PluralForm
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Format {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /**
     * Locale of the app texts (not of the device), so a Polish UI shows
     * "5 grudnia" and "1,2 GB" even on a phone set to English.
     */
    @Volatile
    var locale: Locale = Locale.forLanguageTag("pl-PL")

    fun init(context: Context) {
        locale = Locale.forLanguageTag(context.getString(R.string.locale_tag))
    }

    fun size(bytes: Long): String = SizeFormat.format(bytes, locale)

    /** "5 grudnia" for this year, "3 czerwca 2025" otherwise – like the original app. */
    fun date(millis: Long, locale: Locale = this.locale): String {
        val d = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val pattern = if (d.year == LocalDate.now(zone).year) "d MMMM" else "d MMMM yyyy"
        return DateTimeFormatter.ofPattern(pattern, locale).format(d)
    }

    fun dateTime(millis: Long, locale: Locale = this.locale): String =
        DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", locale).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun time(millis: Long, locale: Locale = this.locale): String =
        DateTimeFormatter.ofPattern("HH:mm", locale).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun items(context: Context, count: Int): String = context.getString(
        when (Plural.polish(count.toLong())) {
            PluralForm.ONE -> R.string.items_one
            PluralForm.FEW -> R.string.items_few
            PluralForm.MANY -> R.string.items_many
        },
        count,
    )

    /** "1 dzień", "7 dni". */
    fun days(context: Context, n: Int): String =
        if (n == 1) context.getString(R.string.days_one) else context.getString(R.string.days_many, n)

    /** "po 1 dniu", "po 30 dniach" (the part after "po"). */
    fun afterDays(context: Context, n: Int): String =
        if (n == 1) context.getString(R.string.after_days_one) else context.getString(R.string.after_days_many, n)

    /** "1 dzień", "30 dni" (how long something lasts). */
    fun duringDays(context: Context, n: Int): String =
        if (n == 1) context.getString(R.string.during_days_one) else context.getString(R.string.during_days_many, n)

    /** Second line of a list row: "3 elementy | 3 czerwca 2025" or "28,4 MB | 5 grudnia". */
    fun subtitle(context: Context, e: FileEntry): String {
        val first = if (e.isDirectory) {
            if (e.childCount >= 0) items(context, e.childCount) else ""
        } else size(e.size)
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
                val pattern = if (day.year == today.year) "d MMMM" else "d MMMM yyyy"
                DateTimeFormatter.ofPattern(pattern, locale).format(day)
            }
        }
    }
}
