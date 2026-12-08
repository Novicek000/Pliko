package app.pliko.convert

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * The FFmpeg command-line tool built by ci/build-ffmpeg.sh (LGPL, only the codecs Pliko needs).
 * It ships as lib/<abi>/libffmpeg.so so Android unpacks it into nativeLibraryDir, the one place an
 * app may start programs from.
 */
object FFmpeg {
    class FFmpegException(message: String) : IOException(message)

    fun binary(context: Context): File? {
        val dir = context.applicationInfo.nativeLibraryDir ?: return null
        return File(dir, "libffmpeg.so").takeIf { it.isFile }
    }

    fun available(context: Context) = binary(context) != null

    /** "file:" stops FFmpeg from reading a name with ':' as a protocol. */
    fun path(f: File) = "file:" + f.absolutePath

    /**
     * Runs FFmpeg with [args] (inputs, options and the output). [onProgress] gets 0..1 when the
     * length is known ([durationMs], or the "Duration:" FFmpeg prints for the first input).
     * Cancelling the coroutine kills the process.
     */
    suspend fun run(context: Context, args: List<String>, durationMs: Long? = null, onProgress: (Float?) -> Unit = {}) {
        val bin = binary(context) ?: throw FFmpegException("FFmpeg is not part of this build")
        withContext(Dispatchers.IO) {
            val cmd = listOf(bin.path, "-hide_banner", "-nostdin", "-y", "-progress", "pipe:1", "-nostats") + args
            val process = ProcessBuilder(cmd).directory(context.cacheDir).start()
            val kill = currentCoroutineContext().job.invokeOnCompletion { process.destroy() }
            val tail = ArrayDeque<String>()
            val duration = java.util.concurrent.atomic.AtomicLong(durationMs?.takeIf { it > 0 } ?: 0L)
            val errReader = thread(name = "ffmpeg-stderr") {
                runCatching {
                    process.errorStream.bufferedReader().forEachLine { line ->
                        if (duration.get() == 0L) {
                            DURATION.find(line)?.let { m ->
                                val (h, mi, s) = m.destructured
                                duration.set(((h.toLong() * 3600 + mi.toLong() * 60) * 1000 + (s.toDouble() * 1000).toLong()).coerceAtLeast(0))
                            }
                        }
                        synchronized(tail) {
                            tail.addLast(line)
                            if (tail.size > 12) tail.removeFirst()
                        }
                    }
                }
            }
            try {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith("out_time_us=")) {
                        val us = line.substringAfter('=').toLongOrNull() ?: return@forEachLine
                        val d = duration.get()
                        onProgress(if (d > 0 && us >= 0) (us / 1000f / d).coerceIn(0f, 1f) else null)
                    }
                }
                val code = process.waitFor()
                errReader.join(2000)
                currentCoroutineContext().ensureActive()
                if (code != 0) {
                    val msg = synchronized(tail) { tail.lastOrNull { it.isNotBlank() } } ?: "exit $code"
                    throw FFmpegException(msg.trim())
                }
            } finally {
                kill.dispose()
                process.destroy()
            }
        }
    }

    private val DURATION = Regex("""Duration: (\d+):(\d+):(\d+(?:\.\d+)?)""")

    /** Scale so the shorter side is at most [shortSide] (0 = keep), always to even sizes. */
    fun scaleFilter(shortSide: Int): String =
        if (shortSide <= 0) "scale=trunc(iw/2)*2:trunc(ih/2)*2"
        else "scale=w='if(gt(iw,ih),-2,trunc(min($shortSide,iw)/2)*2)':h='if(gt(iw,ih),trunc(min($shortSide,ih)/2)*2,-2)'"
}
