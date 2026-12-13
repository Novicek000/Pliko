package app.pliko.media

import android.content.ComponentName
import android.content.Context
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.pliko.PlikoApplication
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The built-in music player: one queue (the music files of the folder the song was opened from),
 * shown as a small card over the screen or, sent to the background ("W tle"), as a bar at the
 * bottom plus the media notification.
 */
object MusicPlayer {
    private var engine: MediaEngine? = null
    private var controller: ListenableFuture<MediaController>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val heldArchives = mutableSetOf<String>()

    private val _active = MutableStateFlow(false)
    /** Something is loaded (playing or paused). */
    val active: StateFlow<Boolean> = _active

    private val _expanded = MutableStateFlow(true)
    /** The card over the screen (true) or the small bar in the background (false). */
    val expanded: StateFlow<Boolean> = _expanded

    private val _failed = MutableStateFlow<String?>(null)
    /** Name of a file that could not be played. */
    val failed: StateFlow<String?> = _failed

    fun engine(context: Context): MediaEngine =
        engine ?: MediaEngine(context, video = false).also { e ->
            e.onFailed = { ref, _ -> _failed.value = ref.name }
            engine = e
        }

    fun current(): MediaEngine? = engine

    fun play(context: Context, queue: List<MediaRef>, index: Int) {
        val app = context.applicationContext
        val e = engine(app)
        releaseArchives(app)
        val container = (app as PlikoApplication).container
        queue.map { it.sourceId }.distinct().filter { it.startsWith("archive:") }.forEach {
            container.sources.holdArchive(it)
            heldArchives += it
        }
        _failed.value = null
        _expanded.value = true
        _active.value = true
        scope.launch { e.setQueue(queue, index) }
        // Binding a controller starts the media session service (notification, lock screen, headset keys).
        if (controller == null) {
            controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        }
    }

    fun sendToBackground() { _expanded.value = false }
    fun bringToFront() { if (_active.value) _expanded.value = true }
    fun clearFailure() { _failed.value = null }

    fun close(context: Context) {
        val app = context.applicationContext
        engine?.exo?.let {
            it.stop()
            it.clearMediaItems()
        }
        _active.value = false
        _failed.value = null
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        app.stopService(android.content.Intent(app, PlaybackService::class.java))
        releaseArchives(app)
    }

    private fun releaseArchives(context: Context) {
        val container = (context.applicationContext as PlikoApplication).container
        heldArchives.forEach { container.sources.releaseArchive(it) }
        heldArchives.clear()
    }
}
