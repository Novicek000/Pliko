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

/** Video → MP4 (H.264 + AAC) with Media3 Transformer, optionally scaled down. */
@UnstableApi
object VideoConverter {
    suspend fun toMp4(context: Context, input: File, output: File, shortSide: Int, onProgress: (Float?) -> Unit) {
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
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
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
