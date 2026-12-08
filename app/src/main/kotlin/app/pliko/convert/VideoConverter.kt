package app.pliko.convert

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Video → any [ConvertTarget.VIDEO_TARGETS] format.
 *
 * H.264 / H.265 come from the phone's own encoder through Media3 Transformer (fast, and the
 * LGPL FFmpeg build has no H.264 encoder); FFmpeg then only repacks them into MKV, MOV, AVI, ...
 * WEBM (VP9), WMV, MPG, OGV and GIF are encoded by FFmpeg. Inputs the phone cannot decode
 * (WMV, MPG, OGV, many AVI/FLV) are first turned into an MPEG-4 intermediate by FFmpeg.
 */
@UnstableApi
object VideoConverter {
    suspend fun convert(context: Context, input: File, output: File, target: ConvertTarget, options: ConvertOptions, onProgress: (Float?) -> Unit) {
        val tmp = File(context.cacheDir, "video-" + System.nanoTime()).apply { mkdirs() }
        try {
            when (target) {
                ConvertTarget.MP4, ConvertTarget.MKV, ConvertTarget.MOV, ConvertTarget.AVI, ConvertTarget.GP3, ConvertTarget.FLV ->
                    hardware(context, input, output, target, options, tmp, onProgress)
                else -> software(context, input, output, target, options, onProgress)
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Phone encoder (H.264/H.265 + AAC) into MP4, then repacked by FFmpeg for other containers. */
    private suspend fun hardware(
        context: Context, input: File, output: File, target: ConvertTarget, options: ConvertOptions, tmp: File,
        onProgress: (Float?) -> Unit,
    ) {
        val hevc = options.hevc && target.hasHevc
        val repack = target != ConvertTarget.MP4
        val share = if (repack) 0.92f else 1f
        val mp4 = if (repack) File(tmp, "encoded.mp4") else output
        val encoded = runCatching {
            toMp4(context, input, mp4, options.videoHeight, hevc) { f -> onProgress(f?.times(share)) }
        }.recoverCatching { first ->
            if (first is kotlinx.coroutines.CancellationException || !FFmpeg.available(context)) throw first
            // The phone cannot read this file: FFmpeg makes an MPEG-4 copy it can read.
            val readable = File(tmp, "readable.mp4")
            FFmpeg.run(context, listOf(
                "-i", FFmpeg.path(input), "-map", "0:v:0", "-map", "0:a:0?", "-vf", FFmpeg.scaleFilter(options.videoHeight),
                "-c:v", "mpeg4", "-q:v", "2", "-c:a", "aac", "-b:a", "192k", FFmpeg.path(readable),
            )) { f -> onProgress(f?.times(share * 0.5f)) }
            toMp4(context, readable, mp4, 0, hevc) { f -> onProgress(f?.let { share * (0.5f + it * 0.5f) }) }
        }
        if (encoded.isFailure) {
            val e = encoded.exceptionOrNull()!!
            if (e is kotlinx.coroutines.CancellationException || !FFmpeg.available(context)) throw e
            // No usable hardware encoder: plain MPEG-4 from FFmpeg in the same container.
            software(context, input, output, target, options, onProgress)
            return
        }
        if (!repack) return
        val args = mutableListOf("-i", FFmpeg.path(mp4), "-map", "0:v:0", "-map", "0:a:0?", "-c:v", "copy")
        when (target) {
            ConvertTarget.AVI -> args += listOf("-bsf:v", if (hevc) "hevc_mp4toannexb" else "h264_mp4toannexb", "-c:a", "libmp3lame", "-b:a", "192k")
            ConvertTarget.GP3 -> args += listOf("-c:a", "copy", "-f", "3gp")
            else -> args += listOf("-c:a", "copy")
        }
        FFmpeg.run(context, args + FFmpeg.path(output)) { f -> onProgress(f?.let { share + it * (1 - share) }) }
    }

    /** Everything FFmpeg encodes itself. */
    private suspend fun software(context: Context, input: File, output: File, target: ConvertTarget, options: ConvertOptions, onProgress: (Float?) -> Unit) {
        val scale = FFmpeg.scaleFilter(options.videoHeight)
        val maps = listOf("-map", "0:v:0", "-map", "0:a:0?")
        val args: List<String> = when (target) {
            ConvertTarget.GIF -> {
                val h = options.videoHeight.takeIf { it > 0 } ?: 480
                listOf(
                    "-t", options.gifSeconds.toString(), "-i", FFmpeg.path(input), "-an",
                    "-vf", "fps=12,${FFmpeg.scaleFilter(h)}:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4",
                    "-loop", "0",
                )
            }
            ConvertTarget.WEBM -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1",
                "-crf", "32", "-b:v", "0", "-c:a", "libvorbis", "-q:a", "5", "-f", "webm",
            )
            ConvertTarget.WMV -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "wmv2", "-q:v", "3", "-c:a", "wmav2", "-b:a", "192k", "-f", "asf",
            )
            ConvertTarget.MPG -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-r", "30", "-c:v", "mpeg2video", "-q:v", "3", "-c:a", "mp2", "-b:a", "192k", "-ar", "48000", "-f", "mpeg",
            )
            ConvertTarget.OGV -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "libtheora", "-q:v", "7", "-c:a", "libvorbis", "-q:a", "5", "-ac", "2", "-f", "ogg",
            )
            ConvertTarget.FLV -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "flv", "-q:v", "3", "-c:a", "libmp3lame", "-b:a", "192k", "-ar", "44100", "-f", "flv",
            )
            ConvertTarget.AVI -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "mpeg4", "-vtag", "xvid", "-q:v", "3", "-c:a", "libmp3lame", "-b:a", "192k", "-f", "avi",
            )
            ConvertTarget.MP4, ConvertTarget.MKV, ConvertTarget.MOV, ConvertTarget.GP3 -> listOf("-i", FFmpeg.path(input)) + maps + listOf(
                "-vf", scale, "-c:v", "mpeg4", "-q:v", "3", "-c:a", "aac", "-b:a", "192k",
                "-f", when (target) { ConvertTarget.MKV -> "matroska"; ConvertTarget.MOV -> "mov"; ConvertTarget.GP3 -> "3gp"; else -> "mp4" },
            )
            else -> error("not a video format: $target")
        }
        val gifMs = if (target == ConvertTarget.GIF) options.gifSeconds * 1000L else null
        FFmpeg.run(context, args + FFmpeg.path(output), durationMs = gifMs, onProgress = onProgress)
    }

    /** Audio track of a video the phone cannot read, as WAV for [AudioConverter]. */
    suspend fun extractWav(context: Context, input: File, output: File, onProgress: (Float?) -> Unit) {
        FFmpeg.run(context, listOf("-i", FFmpeg.path(input), "-vn", "-map", "0:a:0", "-c:a", "pcm_s16le", "-f", "wav", FFmpeg.path(output)), onProgress = onProgress)
    }

    suspend fun toMp4(context: Context, input: File, output: File, shortSide: Int, hevc: Boolean = false, onProgress: (Float?) -> Unit) {
        // Never upscale: only scale when the video is bigger than the chosen size.
        val sourceShort = runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(input.path)
                val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                minOf(w, h)
            } finally {
                r.release()
            }
        }.getOrDefault(0)
        val scale = shortSide > 0 && sourceShort > shortSide
        try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Unit> { cont ->
                    val handler = Handler(Looper.getMainLooper())
                    val holder = ProgressHolder()
                    lateinit var poll: Runnable
                    val transformer = Transformer.Builder(context.applicationContext)
                        .setVideoMimeType(if (hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                handler.removeCallbacks(poll)
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                handler.removeCallbacks(poll)
                                if (cont.isActive) cont.resumeWithException(exportException)
                            }
                        })
                        .build()
                    val effects = if (scale) Effects(emptyList(), listOf(Presentation.createForShortSide(shortSide))) else Effects.EMPTY
                    val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input))).setEffects(effects).build()
                    poll = Runnable {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                        if (cont.isActive) handler.postDelayed(poll, 300)
                    }
                    transformer.start(item, output.path)
                    handler.postDelayed(poll, 300)
                    cont.invokeOnCancellation {
                        handler.post {
                            handler.removeCallbacks(poll)
                            transformer.cancel()
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }
}
