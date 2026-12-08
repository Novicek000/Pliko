package app.pliko.core.season

import java.time.LocalDate
import java.time.Month

/** Decorations falling behind the home screen at certain times of the year. */
enum class Season { NONE, SNOW, PUMPKINS, EGGS }

object Seasons {
    /** Snow all December, pumpkins in the week up to Halloween, Easter eggs from Palm Sunday to Easter Monday. */
    fun byDate(date: LocalDate): Season {
        val easter = easterSunday(date.year)
        return when {
            date.month == Month.DECEMBER -> Season.SNOW
            (date.month == Month.OCTOBER && date.dayOfMonth >= 24) || (date.month == Month.NOVEMBER && date.dayOfMonth == 1) -> Season.PUMPKINS
            !date.isBefore(easter.minusDays(7)) && !date.isAfter(easter.plusDays(1)) -> Season.EGGS
            else -> Season.NONE
        }
    }

    /** Western (Gregorian) Easter Sunday, the anonymous Gregorian algorithm. */
    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /** How long the hidden test menu (and a season picked there) lasts. */
    const val TEST_MENU_MS = 24L * 60 * 60 * 1000
}
