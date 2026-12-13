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

    fun available(context: Context) = FFmpeg.available(context)

    /** A URI for ExoPlayer that plays [ref] converted from [startMs]. */
    fun uri(ref: MediaRef, video: Boolean, startMs: Long, jobId: String? = null): Uri {
        val id = jobId ?: ("t" + ids.incrementAndGet())
        jobs[id] = Job(ref, video)
        return Uri.parse("$SCHEME://$id?start=${startMs.coerceAtLeast(0)}")
    }

    fun jobId(uri: Uri?): String? = uri?.takeIf { it.scheme == SCHEME }?.host

    internal fun args(ref: MediaRef, video: Boolean, startMs: Long): List<String> {
        val start = String.format(java.util.Locale.US, "%.3f", startMs / 1000.0)
        val input = if (ref.localPath != null) {
            // Local file: FFmpeg seeks by itself (fast).
            (if (startMs > 0) listOf("-ss", start) else emptyList()) + listOf("-i", FFmpeg.path(java.io.File(ref.localPath)))
        } else {
            // Streamed through stdin: FFmpeg decodes up to the position and drops it.
            listOf("-i", "pipe:0") + (if (startMs > 0) listOf("-ss", start) else emptyList())
        }
        val codecs = if (video) listOf(
            "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn",
            "-c:v", "mpeg4", "-q:v", "4", "-g", "48", "-pix_fmt", "yuv420p", "-vf", "scale='min(1280,iw)':-2",
            "-c:a", "aac", "-b:a", "192k", "-ac", "2", "-ar", "48000",
        ) else listOf(
            "-map", "0:a:0", "-vn", "-sn", "-dn",
            "-c:a", "aac", "-b:a", "256k", "-ac", "2", "-ar", "48000",
        )
        return listOf("-threads", "0") + input + codecs + listOf("-f", "mpegts", "-muxdelay", "0", "pipe:1")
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
            transferInitializing(dataSpec)
            val cmd = listOf(bin.path, "-hide_banner", "-nostdin".takeIf { job.ref.localPath != null }, "-y")
                .filterNotNull() + args(job.ref, job.video, start)
            val p = ProcessBuilder(cmd).directory(context.cacheDir).start()
            process = p
            thread(name = "transcode-err", isDaemon = true) {
                runCatching {
                    p.errorStream.bufferedReader().forEachLine { line ->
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
