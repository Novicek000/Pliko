package app.pliko.core.season

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SeasonsTest {
    @Test
    fun easterDates() {
        assertEquals(LocalDate.of(2024, 3, 31), Seasons.easterSunday(2024))
        assertEquals(LocalDate.of(2025, 4, 20), Seasons.easterSunday(2025))
        assertEquals(LocalDate.of(2026, 4, 5), Seasons.easterSunday(2026))
        assertEquals(LocalDate.of(2027, 3, 28), Seasons.easterSunday(2027))
        assertEquals(LocalDate.of(2038, 4, 25), Seasons.easterSunday(2038))
    }

    @Test
    fun seasonsByDate() {
        assertEquals(Season.SNOW, Seasons.byDate(LocalDate.of(2026, 12, 1)))
        assertEquals(Season.SNOW, Seasons.byDate(LocalDate.of(2026, 12, 31)))
        assertEquals(Season.NONE, Seasons.byDate(LocalDate.of(2027, 1, 1)))
        assertEquals(Season.PUMPKINS, Seasons.byDate(LocalDate.of(2026, 10, 31)))
        assertEquals(Season.PUMPKINS, Seasons.byDate(LocalDate.of(2026, 11, 1)))
        assertEquals(Season.NONE, Seasons.byDate(LocalDate.of(2026, 11, 2)))
        assertEquals(Season.EGGS, Seasons.byDate(LocalDate.of(2026, 4, 5)))
        assertEquals(Season.EGGS, Seasons.byDate(LocalDate.of(2026, 4, 6)))
        assertEquals(Season.EGGS, Seasons.byDate(LocalDate.of(2026, 3, 29)))
        assertEquals(Season.NONE, Seasons.byDate(LocalDate.of(2026, 4, 7)))
        assertEquals(Season.NONE, Seasons.byDate(LocalDate.of(2026, 7, 1)))
    }
}
