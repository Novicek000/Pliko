package app.pliko.ui.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.media.SubtitleCue
import app.pliko.core.media.Subtitles
import app.pliko.media.MediaEngine
import app.pliko.media.MediaRef
import app.pliko.media.Transcoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** One row of the subtitles / audio track list. */
data class TrackOption(val id: String, val title: String, val detail: String?, val selected: Boolean, val enabled: Boolean = true)

/**
 * Audio tracks and subtitles of the video that is playing, from three places: tracks the phone plays
 * itself (ExoPlayer), streams FFmpeg converts (files the phone cannot decode) and subtitle files lying
 * next to the video ("Film.srt", "Film.pl.txt"...). Pliko draws the subtitles itself: ExoPlayer's
 * cues for built-in ones, [ownCues] for files and converted videos.
 */
@OptIn(UnstableApi::class)
class VideoTracks(private val context: Context, private val engine: MediaEngine) {
    private class External(val name: String, val tag: String, val cues: List<SubtitleCue>)

    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var nativeCues by mutableStateOf<List<Cue>>(emptyList())
        private set

    /** Subtitles Pliko shows itself: from a file next to the video or written by FFmpeg. */
    var ownCues by mutableStateOf<List<SubtitleCue>>(emptyList())
        private set

    /** Position the [ownCues] times count from (start of the FFmpeg run for converted videos). */
    var ownOffset by mutableStateOf(0L)
        private set

    private var externals by mutableStateOf<List<External>>(emptyList())
    private var external by mutableIntStateOf(-1)

    /** Converted video: the subtitle stream that is shown (-1 = none). */
    private var convertedShown by mutableIntStateOf(-1)
    var converting by mutableStateOf(false)
        private set
    private var streams by mutableStateOf<Transcoder.InputStreams?>(null)
    private var loadedFor: String? = null

    val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) { this@VideoTracks.tracks = tracks }
        override fun onCues(cueGroup: CueGroup) { nativeCues = cueGroup.cues }
    }

    /** True when there is something to choose: any subtitles, or more than one audio track. */
    val hasSubtitles: Boolean get() = subtitleOptions().size > 1
    val hasAudioChoice: Boolean get() = audioOptions().size > 1

    /** Called when another video of the list starts: built-in choices go back to the file's defaults. */
    suspend fun load(ref: MediaRef?) {
        if (ref == null || ref.key == loadedFor) return
        loadedFor = ref.key
        external = -1
        convertedShown = -1
        ownCues = emptyList()
        streams = null
        engine.exo.trackSelectionParameters = engine.exo.trackSelectionParameters.buildUpon()
            .clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        val found = withContext(Dispatchers.IO) { findExternal(ref) }
        if (loadedFor != ref.key) return
        externals = found
        // A subtitle file with the video's name is meant for it: show it unless the video has its own.
        if (found.isNotEmpty()) {
            kotlinx.coroutines.delay(1500)
            if (loadedFor == ref.key && external < 0 && selectedNativeText() == null && convertedShown < 0) {
                val lang = Locale.getDefault().language
                val best = found.indexOfFirst { languageOf(it.tag)?.language == lang }.takeIf { it >= 0 } ?: 0
                selectExternal(best)
            }
        }
    }

    /** Converted videos: picks up FFmpeg's stream list and the subtitles it writes. Called a few times a second. */
    suspend fun poll() {
        val run = engine.convertedRun
        converting = run != null
        if (run == null) return
        if (streams == null) streams = Transcoder.streams[run.first]
        if (external >= 0 || convertedShown < 0) return
        if (engine.convertedStreams.second != convertedShown) return
        val file = Transcoder.subtitleFile(context, run.first)
        val cues = withContext(Dispatchers.IO) {
            if (file.exists()) runCatching { Subtitles.parse(file.readText()) }.getOrNull() else null
        } ?: return
        ownOffset = run.second
        ownCues = cues
    }

    fun audioOptions(): List<TrackOption> {
        val run = engine.convertedRun
        if (run != null) {
            val list = streams?.audio ?: return emptyList()
            val chosen = engine.convertedStreams.first
            return list.map { s ->
                TrackOption(
                    "ca:${s.ordinal}", languageTitle(s.language, s.title, s.ordinal),
                    detail(s.title.takeIf { s.language != null }, codecName(s.codec), s.channels),
                    selected = s.ordinal == chosen,
                )
            }
        }
        val out = ArrayList<TrackOption>()
        var ordinal = 0
        tracks.groups.forEach { g ->
            if (g.type != C.TRACK_TYPE_AUDIO) return@forEach
            for (t in 0 until g.length) {
                val f = g.getTrackFormat(t)
                val supported = g.isTrackSupported(t)
                if (!supported && !engine.canConvert) continue
                out.add(
                    TrackOption(
                        "na:$ordinal:$t", languageTitle(f.language, f.label, ordinal),
                        detail(
                            f.label.takeIf { f.language != null }, mimeName(f.sampleMimeType ?: f.codecs), channels(f.channelCount),
                            if (supported) null else context.getString(R.string.player_track_convert),
                        ),
                        selected = g.isTrackSelected(t), enabled = true,
                    ),
                )
            }
            ordinal++
        }
        return out
    }

    fun subtitleOptions(): List<TrackOption> {
        val out = ArrayList<TrackOption>()
        val off = external < 0 && (if (engine.convertedRun != null) convertedShown < 0 else selectedNativeText() == null)
        out.add(TrackOption("off", context.getString(R.string.player_subtitles_off), null, off))
        if (engine.convertedRun != null) {
            streams?.subtitles?.forEach { s ->
                out.add(
                    TrackOption(
                        "cs:${s.ordinal}", languageTitle(s.language, s.title, s.ordinal),
                        detail(
                            s.title.takeIf { s.language != null }, context.getString(R.string.player_subtitles_embedded),
                            if (s.isText) null else context.getString(R.string.player_subtitles_picture),
                        ),
                        selected = external < 0 && convertedShown == s.ordinal, enabled = s.isText,
                    ),
                )
            }
        } else {
            val selected = selectedNativeText()
            var ordinal = 0
            tracks.groups.forEach { g ->
                if (g.type != C.TRACK_TYPE_TEXT) return@forEach
                for (t in 0 until g.length) {
                    if (!g.isTrackSupported(t)) continue
                    val f = g.getTrackFormat(t)
                    out.add(
                        TrackOption(
                            "nt:${tracks.groups.indexOf(g)}:$t", languageTitle(f.language, f.label, ordinal),
                            detail(f.label.takeIf { f.language != null }, context.getString(R.string.player_subtitles_embedded)),
                            selected = external < 0 && selected == (tracks.groups.indexOf(g) to t),
                        ),
                    )
                }
                ordinal++
            }
        }
        externals.forEachIndexed { i, e ->
            val lang = languageOf(e.tag)
            out.add(
                TrackOption(
                    "x:$i", lang?.let { displayName(it) } ?: e.tag.ifEmpty { context.getString(R.string.player_subtitles) },
                    context.getString(R.string.player_subtitles_file, e.name), selected = external == i,
                ),
            )
        }
        return out
    }

    fun select(option: TrackOption) {
        val p = option.id.split(':')
        val exo = engine.exo
        when (p[0]) {
            "off" -> {
                external = -1
                ownCues = emptyList()
                convertedShown = -1
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            }
            "x" -> selectExternal(p[1].toInt())
            "nt" -> {
                external = -1
                ownCues = emptyList()
                val g = tracks.groups.getOrNull(p[1].toInt()) ?: return
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, p[2].toInt())).build()
            }
            "cs" -> {
                external = -1
                ownCues = emptyList()
                val s = p[1].toInt()
                convertedShown = s
                if (engine.convertedStreams.second != s) engine.convertWith(subtitle = s)
            }
            "ca" -> {
                val a = p[1].toInt()
                if (engine.convertedStreams.first != a) engine.convertWith(audio = a)
            }
            "na" -> {
                val ordinal = p[1].toInt()
                val t = p[2].toInt()
                val g = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(ordinal) ?: return
                if (g.isTrackSupported(t)) {
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, t)).build()
                } else {
                    // The phone cannot decode this one (DTS, TrueHD...): FFmpeg plays it from here on.
                    engine.convertWith(audio = ordinal)
                }
            }
        }
    }

    private fun selectExternal(i: Int) {
        val e = externals.getOrNull(i) ?: return
        external = i
        convertedShown = -1
        ownOffset = 0
        ownCues = e.cues
        engine.exo.trackSelectionParameters = engine.exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    /** The built-in subtitle track playing now, as (group index, track index). */
    private fun selectedNativeText(): Pair<Int, Int>? {
        if (C.TRACK_TYPE_TEXT in engine.exo.trackSelectionParameters.disabledTrackTypes) return null
        tracks.groups.forEachIndexed { gi, g ->
            if (g.type == C.TRACK_TYPE_TEXT) for (t in 0 until g.length) if (g.isTrackSelected(t)) return gi to t
        }
        return null
    }

    /** Subtitle files next to the video, on the phone or on any network share / cloud. */
    private fun findExternal(ref: MediaRef): List<External> {
        val lang = Locale.getDefault().language
        val fps = 23.976
        val candidates: List<Pair<String, () -> ByteArray>> = runCatching {
            val local = ref.localPath
            if (local != null) {
                File(local).parentFile?.listFiles().orEmpty()
                    .filter { it.isFile && it.length() < MAX_SIZE && Subtitles.belongsTo(it.name, ref.name) }
                    .map { f -> f.name to { f.readBytes() } }
            } else {
                val source = (context.applicationContext as PlikoApplication).container.sources.get(ref.sourceId) ?: return emptyList()
                val parent = ref.path.substringBeforeLast('/', "").ifEmpty { "/" }
                source.list(parent)
                    .filter { !it.isDirectory && it.size in 0 until MAX_SIZE && Subtitles.belongsTo(it.name, ref.name) }
                    .map { e -> e.name to { source.openInput(e.path).use { it.readBytes() } } }
            }
        }.getOrDefault(emptyList())
        return candidates.sortedBy { it.first.lowercase() }.mapNotNull { (name, read) ->
            runCatching {
                val cues = Subtitles.parse(Subtitles.decode(read(), lang), fps)
                if (cues.isEmpty()) null else External(name, Subtitles.tag(name, ref.name), cues)
            }.getOrNull()
        }
    }

    private fun languageOf(code: String?): Locale? {
        val c = code?.trim()?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
        val normalized = Util.normalizeLanguageCode(c.lowercase()) ?: return null
        val locale = Locale.forLanguageTag(normalized)
        val name = locale.getDisplayLanguage(Locale.getDefault())
        return if (name.isBlank() || name.equals(normalized, ignoreCase = true) || locale.language.isEmpty()) null else locale
    }

    private fun displayName(l: Locale): String = l.getDisplayLanguage(Locale.getDefault())
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

    private fun languageTitle(language: String?, label: String?, ordinal: Int): String =
        languageOf(language)?.let { displayName(it) }
            ?: label?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.player_track_n, ordinal + 1)

    private fun detail(vararg parts: String?) = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { null }

    private fun channels(n: Int) = when (n) {
        Format.NO_VALUE, 0 -> null
        1 -> "mono"
        2 -> "stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$n ch"
    }

    private fun mimeName(mime: String?): String? = when (mime) {
        null -> null
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_AC3 -> "AC3"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC3"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun codecName(codec: String) = when (codec) {
        "aac" -> "AAC"; "ac3" -> "AC3"; "eac3" -> "E-AC3"; "dts" -> "DTS"; "truehd" -> "TrueHD"; "mp3" -> "MP3"
        "opus" -> "Opus"; "vorbis" -> "Vorbis"; "flac" -> "FLAC"
        else -> codec.uppercase()
    }

    private companion object {
        const val MAX_SIZE = 4L * 1024 * 1024
    }
}
