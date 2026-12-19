package app.pliko.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import app.pliko.convert.FFmpeg
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * For files Android cannot play itself (WMV, WMA, APE, RealMedia, DTS on most phones...): Pliko's
 * FFmpeg converts them while they play, into MPEG-TS (MPEG-4 video + AAC audio) that ExoPlayer
 * reads from FFmpeg's output. The input is read from the source as it plays, so it works for
 * network shares and clouds too. Seeking restarts FFmpeg at the new position.
 */
object Transcoder {
    const val SCHEME = "pliko-transcode"

    private class Job(val ref: MediaRef, val video: Boolean)

    private val jobs = ConcurrentHashMap<String, Job>()
    private val ids = AtomicInteger()

    /** Lengths FFmpeg reported ("Duration:"), by job id. */
    val durations = ConcurrentHashMap<String, Long>()

    /** Audio and subtitle streams of the input as FFmpeg listed them, by job id. */
    val streams = ConcurrentHashMap<String, InputStreams>()

    /** One audio or subtitle stream of the input; [ordinal] counts streams of the same kind (FFmpeg's 0:a:N / 0:s:N). */
    data class StreamInfo(val ordinal: Int, val language: String?, val codec: String, val title: String?, val channels: String?, val isDefault: Boolean) {
        /** Subtitles FFmpeg can turn into SubRip (pictures like PGS / DVD cannot). */
        val isText: Boolean get() = codec in TEXT_SUBTITLES
    }

    data class InputStreams(val audio: List<StreamInfo>, val subtitles: List<StreamInfo>)

    private val TEXT_SUBTITLES = setOf("subrip", "srt", "ass", "ssa", "mov_text", "webvtt", "text")

    fun available(context: Context) = FFmpeg.available(context)

    /**
     * A URI for ExoPlayer that plays [ref] converted from [startMs], with audio stream [audio] and, when
     * [subtitle] is set, that subtitle stream written as SubRip to [subtitleFile] while it plays.
     */
    fun uri(ref: MediaRef, video: Boolean, startMs: Long, jobId: String? = null, audio: Int = 0, subtitle: Int = -1): Uri {
        val id = jobId ?: ("t" + ids.incrementAndGet())
        jobs[id] = Job(ref, video)
        return Uri.parse("$SCHEME://$id?start=${startMs.coerceAtLeast(0)}&a=${audio.coerceAtLeast(0)}&s=$subtitle")
    }

    /** Where the subtitles of a converted video go (times count from the start of that FFmpeg run). */
    fun subtitleFile(context: Context, jobId: String): java.io.File =
        java.io.File(context.cacheDir, "transcode-subs/$jobId.srt")

    fun jobId(uri: Uri?): String? = uri?.takeIf { it.scheme == SCHEME }?.host

    internal fun args(ref: MediaRef, video: Boolean, startMs: Long, audio: Int = 0, subtitle: Int = -1, subtitleOut: String? = null): List<String> {
        val start = String.format(java.util.Locale.US, "%.3f", startMs / 1000.0)
        val input = if (ref.localPath != null) {
            // Local file: FFmpeg seeks by itself (fast).
            (if (startMs > 0) listOf("-ss", start) else emptyList()) + listOf("-i", FFmpeg.path(java.io.File(ref.localPath)))
        } else {
            // Streamed through stdin: FFmpeg decodes up to the position and drops it.
            listOf("-i", "pipe:0") + (if (startMs > 0) listOf("-ss", start) else emptyList())
        }
        val codecs = if (video) listOf(
            "-map", "0:v:0", "-map", "0:a:$audio?", "-sn", "-dn",
            "-c:v", "mpeg4", "-q:v", "4", "-g", "48", "-pix_fmt", "yuv420p", "-vf", "scale='min(1280,iw)':-2",
            "-c:a", "aac", "-b:a", "192k", "-ac", "2", "-ar", "48000",
        ) else listOf(
            "-map", "0:a:$audio", "-vn", "-sn", "-dn",
            "-c:a", "aac", "-b:a", "256k", "-ac", "2", "-ar", "48000",
        )
        // Second output: the chosen subtitles as SubRip, flushed line by line so they can be shown while playing.
        val subs = if (video && subtitle >= 0 && subtitleOut != null) {
            (if (ref.localPath == null && startMs > 0) listOf("-ss", start) else emptyList()) +
                listOf("-map", "0:s:$subtitle", "-c:s", "subrip", "-f", "srt", "-flush_packets", "1", subtitleOut)
        } else emptyList()
        return listOf("-threads", "0") + input + codecs + listOf("-f", "mpegts", "-muxdelay", "0", "pipe:1") + subs
    }

    private val STREAM = Regex("""^\s*Stream #0:\d+(?:\[[^\]]*\])?(?:\(([^)]*)\))?: (Audio|Subtitle): ([A-Za-z0-9_]+)(.*)$""")
    private val TITLE = Regex("""^\s*title\s*:\s*(.+)$""")
    private val CHANNELS = Regex("""\b(mono|stereo|\d\.\d(?:\([a-z]+\))?|\d+ channels)\b""")

    /** Reads the "Stream #0:N(lang): Audio / Subtitle" lines of FFmpeg's input listing. */
    internal fun parseStreams(lines: List<String>): InputStreams {
        val audio = ArrayList<StreamInfo>()
        val subs = ArrayList<StreamInfo>()
        var last: Pair<Boolean, Int>? = null
        for (line in lines) {
            if (line.startsWith("Output #") || line.startsWith("Stream mapping")) break
            val m = STREAM.find(line)
            if (m != null) {
                val (lang, kind, codec, rest) = m.destructured
                val language = lang.takeIf { it.isNotBlank() && it != "und" }
                val isDefault = rest.contains("(default)")
                if (kind == "Audio") {
                    audio.add(StreamInfo(audio.size, language, codec, null, CHANNELS.find(rest)?.groupValues?.get(1)?.substringBefore('(')?.let {
                        when (it) { "1 channels" -> "mono"; "2 channels" -> "stereo"; else -> it.replace(" channels", " ch") }
                    }, isDefault))
                    last = true to audio.size - 1
                } else {
                    subs.add(StreamInfo(subs.size, language, codec, null, null, isDefault))
                    last = false to subs.size - 1
                }
                continue
            }
            if (line.trimStart().startsWith("Stream #")) { last = null; continue }
            val t = TITLE.find(line) ?: continue
            val (isAudio, i) = last ?: continue
            if (isAudio) audio[i] = audio[i].copy(title = t.groupValues[1].trim()) else subs[i] = subs[i].copy(title = t.groupValues[1].trim())
        }
        return InputStreams(audio, subs)
    }

    @UnstableApi
    class DataSource(private val context: Context) : BaseDataSource(true) {
        private var process: Process? = null
        private var output: InputStream? = null
        private var uri: Uri? = null
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            val id = jobId(dataSpec.uri) ?: throw IOException("not a transcode uri")
            val job = jobs[id] ?: throw IOException("unknown transcode job")
            val bin = FFmpeg.binary(context) ?: throw IOException("FFmpeg is not part of this build")
            val start = dataSpec.uri.getQueryParameter("start")?.toLongOrNull() ?: 0L
            val audio = dataSpec.uri.getQueryParameter("a")?.toIntOrNull() ?: 0
            val subtitle = dataSpec.uri.getQueryParameter("s")?.toIntOrNull() ?: -1
            val subFile = subtitleFile(context, id)
            subFile.delete()
            if (subtitle >= 0) subFile.parentFile?.mkdirs()
            transferInitializing(dataSpec)
            val cmd = listOf(bin.path, "-hide_banner", "-nostdin".takeIf { job.ref.localPath != null }, "-y")
                .filterNotNull() + args(job.ref, job.video, start, audio, subtitle, subFile.path)
            val p = ProcessBuilder(cmd).directory(context.cacheDir).start()
            process = p
            thread(name = "transcode-err", isDaemon = true) {
                runCatching {
                    val header = ArrayList<String>()
                    var listed = streams.containsKey(id)
                    p.errorStream.bufferedReader().forEachLine { line ->
                        if (!listed) {
                            header.add(line)
                            if (line.startsWith("Output #") || line.startsWith("Stream mapping") || header.size > 400) {
                                streams[id] = parseStreams(header)
                                listed = true
                            }
                        }
                        if (!durations.containsKey(id)) {
                            DURATION.find(line)?.let { m ->
                                val (h, mi, s) = m.destructured
                                durations[id] = (h.toLong() * 3600 + mi.toLong() * 60) * 1000 + (s.toDouble() * 1000).toLong()
                            }
                        }
                    }
                }
            }
            if (job.ref.localPath == null) {
                thread(name = "transcode-in", isDaemon = true) {
                    runCatching {
                        job.ref.openInput(context).use { input -> p.outputStream.use { input.copyTo(it, 256 * 1024) } }
                    }
                    runCatching { p.outputStream.close() }
                }
            }
            output = p.inputStream
            opened = true
            transferStarted(dataSpec)
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val n = output?.read(buffer, offset, length) ?: return C.RESULT_END_OF_INPUT
            if (n < 0) {
                val code = runCatching { process?.waitFor() }.getOrNull()
                if (code != null && code != 0) throw IOException("FFmpeg exit $code")
                return C.RESULT_END_OF_INPUT
            }
            bytesTransferred(n)
            return n
        }

        override fun getUri(): Uri? = uri

        override fun close() {
            runCatching { output?.close() }
            process?.destroy()
            process = null
            output = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private val DURATION = Regex("""Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)""")
}
