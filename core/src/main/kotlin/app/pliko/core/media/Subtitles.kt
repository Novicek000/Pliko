package app.pliko.core.media

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** One subtitle line on screen from [startMs] to [endMs]. Lines are separated by '\n', without formatting tags. */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * Subtitle files next to a video: SubRip (.srt), WebVTT (.vtt), SubStation Alpha (.ass / .ssa),
 * MicroDVD ({100}{200}…), MPL2 ([10][20]…) and TMPlayer (0:01:02:…), which are common as .txt / .sub.
 */
object Subtitles {
    val EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub", "txt", "mpl")

    /** True when [name] can be a subtitle file of the video called [videoName] ("Film.mkv" → "Film.srt", "Film.pl.srt"...). */
    fun belongsTo(name: String, videoName: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in EXTENSIONS) return false
        val base = videoName.substringBeforeLast('.').lowercase()
        val sub = name.substringBeforeLast('.').lowercase()
        if (sub == base) return true
        return sub.startsWith(base) && sub.length > base.length && sub[base.length] in ".-_ ["
    }

    /** What the file name adds after the video's name ("Film.pl.srt" → "pl"), or "" when nothing. */
    fun tag(name: String, videoName: String): String {
        val base = videoName.substringBeforeLast('.')
        val sub = name.substringBeforeLast('.')
        return sub.drop(base.length).trim(' ', '.', '-', '_', '[', ']')
    }

    /**
     * Reads the text: UTF-8 (with or without BOM), UTF-16 with BOM, otherwise the old Windows code page
     * of [language] (Polish subtitles are often Windows-1250).
     */
    fun decode(bytes: ByteArray, language: String = "en"): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        try {
            return Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString()
        } catch (_: CharacterCodingException) {
        }
        val page = when (language.lowercase()) {
            "pl", "cs", "sk", "hu", "hr", "sl", "ro", "bs", "sr" -> "windows-1250"
            "uk", "ru", "be", "bg", "mk" -> "windows-1251"
            "el" -> "windows-1253"
            "tr" -> "windows-1254"
            "ar" -> "windows-1256"
            else -> "windows-1252"
        }
        return String(bytes, runCatching { Charset.forName(page) }.getOrDefault(Charsets.ISO_8859_1))
    }

    /** Parses any of the supported formats; [fps] is needed for MicroDVD (frames instead of times). */
    fun parse(text: String, fps: Double = 23.976): List<SubtitleCue> {
        val t = text.replace("\r\n", "\n").replace('\r', '\n').trimStart('\uFEFF')
        val firstLine = t.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return emptyList()
        val cues = when {
            firstLine.startsWith("WEBVTT") -> parseSrt(t)
            t.contains("[Events]", ignoreCase = true) || firstLine.startsWith("[Script Info]", ignoreCase = true) -> parseAss(t)
            MICRODVD.matches(firstLine) -> parseMicroDvd(t, fps)
            MPL2.matches(firstLine) -> parseMpl2(t)
            TMPLAYER.matches(firstLine) -> parseTmPlayer(t)
            else -> parseSrt(t)
        }
        return cues.filter { it.text.isNotBlank() && it.endMs > it.startMs }.sortedBy { it.startMs }
    }

    /** The cues to show at [positionMs] (several can overlap). */
    fun at(cues: List<SubtitleCue>, positionMs: Long): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        // Last cue that starts at or before the position, then look back for longer ones still on screen.
        var lo = 0
        var hi = cues.size - 1
        var last = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) { last = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (last < 0) return emptyList()
        val out = ArrayList<SubtitleCue>(2)
        var i = last
        while (i >= 0 && last - i < 20) {
            val c = cues[i]
            if (c.endMs > positionMs) out.add(0, c)
            i--
        }
        return out
    }

    private val TIME_LINE = Regex("""((?:\d+:)?\d{1,2}:\d{2}[,.]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[,.]\d{1,3})""")
    private val MICRODVD = Regex("""^\{\d+\}\{\d*\}.*""")
    private val MPL2 = Regex("""^\[\d+\]\[\d*\].*""")
    private val TMPLAYER = Regex("""^\d{1,2}:\d{2}:\d{2}[:=].*""")
    private val HTML_TAG = Regex("""</?[a-zA-Z][^>]*>""")
    private val ASS_TAG = Regex("""\{[^}]*\}""")

    private fun time(s: String): Long {
        val parts = s.replace(',', '.').split(':')
        var ms = 0L
        val last = parts.last()
        val secParts = last.split('.')
        ms += secParts[0].toLong() * 1000
        if (secParts.size > 1) ms += secParts[1].padEnd(3, '0').take(3).toLong()
        val rest = parts.dropLast(1).reversed()
        if (rest.isNotEmpty()) ms += rest[0].toLong() * 60_000
        if (rest.size > 1) ms += rest[1].toLong() * 3_600_000
        return ms
    }

    private fun clean(s: String) = s.replace(HTML_TAG, "").replace(ASS_TAG, "")
        .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
        .lines().joinToString("\n") { it.trim() }.trim()

    /** SubRip and WebVTT: a "start --> end" line, then text up to an empty line. */
    private fun parseSrt(t: String): List<SubtitleCue> {
        val out = ArrayList<SubtitleCue>()
        val lines = t.lines()
        var i = 0
        while (i < lines.size) {
            val m = TIME_LINE.find(lines[i])
            if (m == null) { i++; continue }
            val start = time(m.groupValues[1])
            val end = time(m.groupValues[2])
            i++
            val text = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank() && TIME_LINE.find(lines[i]) == null) {
                if (text.isNotEmpty()) text.append('\n')
                text.append(lines[i])
                i++
            }
            // A number line right before the next time line belongs to the next cue (SubRip without blank lines).
            var body = text.toString()
            if (i < lines.size && TIME_LINE.find(lines[i]) != null) {
                val bl = body.lines()
                if (bl.size > 1 && bl.last().trim().all { it.isDigit() }) body = bl.dropLast(1).joinToString("\n")
            }
            out.add(SubtitleCue(start, end, clean(body)))
        }
        return out
    }

    /** SubStation Alpha: "Dialogue:" lines in [Events], fields as the "Format:" line says. */
    private fun parseAss(t: String): List<SubtitleCue> {
        val out = ArrayList<SubtitleCue>()
        var format = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        var inEvents = false
        for (raw in t.lines()) {
            val line = raw.trim()
            if (line.startsWith("[")) { inEvents = line.equals("[Events]", ignoreCase = true); continue }
            if (!inEvents) continue
            when {
                line.startsWith("Format:", ignoreCase = true) ->
                    format = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                line.startsWith("Dialogue:", ignoreCase = true) -> {
                    val fields = line.substringAfter(':').split(',', limit = format.size)
                    if (fields.size < format.size) continue
                    val s = fields[format.indexOf("start")].trim()
                    val e = fields[format.indexOf("end")].trim()
                    val text = fields[format.indexOf("text").takeIf { it >= 0 } ?: (format.size - 1)]
                    runCatching { out.add(SubtitleCue(time(s), time(e), clean(text))) }
                }
            }
        }
        return out
    }

    /** {start frame}{end frame}Line 1|Line 2 */
    private fun parseMicroDvd(t: String, fps: Double): List<SubtitleCue> {
        val out = ArrayList<SubtitleCue>()
        val re = Regex("""^\{(\d+)\}\{(\d*)\}(.*)""")
        var rate = fps
        for (line in t.lines()) {
            val m = re.find(line.trim()) ?: continue
            val a = m.groupValues[1].toLong()
            val b = m.groupValues[2].toLongOrNull()
            val text = m.groupValues[3]
            // {1}{1}23.976 sets the frame rate.
            val declared = if (a <= 1 && (b ?: 0) <= 1) text.trim().toDoubleOrNull()?.takeIf { it in 5.0..120.0 } else null
            if (declared != null) { rate = declared; continue }
            val start = (a * 1000 / rate).toLong()
            val end = b?.let { (it * 1000 / rate).toLong() } ?: (start + 3000)
            out.add(SubtitleCue(start, end, clean(text.replace('|', '\n').split('\n').joinToString("\n") { it.trimStart('/') })))
        }
        return out
    }

    /** [start ds][end ds]/Italic|Line 2 (tenths of a second). */
    private fun parseMpl2(t: String): List<SubtitleCue> {
        val out = ArrayList<SubtitleCue>()
        val re = Regex("""^\[(\d+)\]\[(\d*)\](.*)""")
        for (line in t.lines()) {
            val m = re.find(line.trim()) ?: continue
            val start = m.groupValues[1].toLong() * 100
            val end = m.groupValues[2].toLongOrNull()?.times(100) ?: (start + 3000)
            out.add(SubtitleCue(start, end, clean(m.groupValues[3].split('|').joinToString("\n") { it.trimStart('/') })))
        }
        return out
    }

    /** 0:01:02:Text|Line 2 — no end time: until the next line, at most 5 s. */
    private fun parseTmPlayer(t: String): List<SubtitleCue> {
        val re = Regex("""^(\d{1,2}):(\d{2}):(\d{2})[:=](.*)""")
        val items = t.lines().mapNotNull { line ->
            re.find(line.trim())?.let { m ->
                val (h, mi, s, text) = m.destructured
                ((h.toLong() * 3600 + mi.toLong() * 60 + s.toLong()) * 1000) to text
            }
        }
        return items.mapIndexed { i, (start, text) ->
            val next = items.getOrNull(i + 1)?.first ?: (start + 5000)
            SubtitleCue(start, minOf(next, start + 5000).coerceAtLeast(start + 1000), clean(text.split('|').joinToString("\n") { it.trimStart('/') }))
        }
    }
}
