package app.pliko.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlesTest {
    @Test
    fun srt() {
        val cues = Subtitles.parse(
            """
            1
            00:00:01,000 --> 00:00:02,500
            <i>Cześć</i>
            świecie

            2
            00:01:00,040 --> 00:01:03,000
            Drugi
            """.trimIndent(),
        )
        assertEquals(listOf(SubtitleCue(1000, 2500, "Cześć\nświecie"), SubtitleCue(60_040, 63_000, "Drugi")), cues)
        assertEquals("Drugi", Subtitles.at(cues, 61_000).single().text)
        assertTrue(Subtitles.at(cues, 3000).isEmpty())
        assertTrue(Subtitles.at(cues, 500).isEmpty())
    }

    @Test
    fun vtt() {
        val cues = Subtitles.parse("WEBVTT\n\n00:01.000 --> 00:02.000 align:middle\nHej\n\n01:00:00.000 --> 01:00:01.000\nPóźniej\n")
        assertEquals(listOf(SubtitleCue(1000, 2000, "Hej"), SubtitleCue(3_600_000, 3_601_000, "Później")), cues)
    }

    @Test
    fun ass() {
        val cues = Subtitles.parse(
            """
            [Script Info]
            Title: x

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:05.10,0:00:07.00,Default,,0,0,0,,{\i1}Raz, dwa\Ntrzy
            """.trimIndent(),
        )
        assertEquals(listOf(SubtitleCue(5100, 7000, "Raz, dwa\ntrzy")), cues)
    }

    @Test
    fun microDvdMpl2TmPlayer() {
        assertEquals(
            listOf(SubtitleCue(4000, 8000, "Linia\nkursywa")),
            Subtitles.parse("{1}{1}25\n{100}{200}Linia|/kursywa\n"),
        )
        assertEquals(listOf(SubtitleCue(1000, 2500, "A\nB")), Subtitles.parse("[10][25]A|/B\n"))
        val tm = Subtitles.parse("00:00:01:Jeden\n00:00:03:Dwa\n")
        assertEquals(SubtitleCue(1000, 3000, "Jeden"), tm[0])
        assertEquals(SubtitleCue(3000, 8000, "Dwa"), tm[1])
    }

    @Test
    fun encodings() {
        val cp1250 = "Zażółć gęślą jaźń".toByteArray(charset("windows-1250"))
        assertEquals("Zażółć gęślą jaźń", Subtitles.decode(cp1250, "pl"))
        assertEquals("Zażółć", Subtitles.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Zażółć".toByteArray(), "pl"))
    }

    @Test
    fun names() {
        assertTrue(Subtitles.belongsTo("Film.srt", "Film.mkv"))
        assertTrue(Subtitles.belongsTo("film.PL.srt", "Film.mkv"))
        assertTrue(Subtitles.belongsTo("Film_napisy.txt", "Film.mkv"))
        assertFalse(Subtitles.belongsTo("Film2.srt", "Film.mkv"))
        assertFalse(Subtitles.belongsTo("Film.nfo", "Film.mkv"))
        assertEquals("PL", Subtitles.tag("Film.PL.srt", "Film.mkv"))
        assertEquals("", Subtitles.tag("Film.srt", "Film.mkv"))
    }
}
