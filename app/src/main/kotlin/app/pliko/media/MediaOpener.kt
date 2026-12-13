package app.pliko.media

import android.content.Context
import app.pliko.PlikoApplication
import app.pliko.core.fs.FileEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** A full-screen viewer waiting to be shown (photos or a video); see ui/player/ViewerHost. */
sealed class ViewerRequest {
    abstract val items: List<MediaRef>
    abstract val index: Int
    data class Images(override val items: List<MediaRef>, override val index: Int) : ViewerRequest()
    data class Video(override val items: List<MediaRef>, override val index: Int) : ViewerRequest()
}

/**
 * Decides whether a photo, video or music file opens in Pliko's own viewer (the default, per type
 * in Settings → Odtwarzanie) or in another app.
 */
object MediaOpener {
    private val _viewer = MutableStateFlow<ViewerRequest?>(null)
    val viewer: StateFlow<ViewerRequest?> = _viewer

    fun closeViewer() { _viewer.value = null }

    /** For tests: open a viewer directly. */
    fun show(request: ViewerRequest) { _viewer.value = request }

    fun builtIn(context: Context, kind: MediaKind): Boolean {
        val s = (context.applicationContext as PlikoApplication).container.settings.current
        return when (kind) {
            MediaKind.IMAGE -> s.builtInImages
            MediaKind.VIDEO -> s.builtInVideo
            MediaKind.AUDIO -> s.builtInAudio
        }
    }

    /**
     * Opens [target] in the built-in viewer when that is the setting for its type. [siblings] (in the
     * order shown, [target] among them) become the photos to swipe through or the music queue.
     * Returns false when another app should open it.
     */
    fun open(context: Context, target: MediaRef, siblings: List<MediaRef> = listOf(target)): Boolean {
        val kind = MediaKind.of(target.name) ?: return false
        if (!builtIn(context, kind)) return false
        val same = siblings.filter { MediaKind.of(it.name) == kind }.ifEmpty { listOf(target) }
        val index = same.indexOfFirst { it.key == target.key }.takeIf { it >= 0 }
        val items = if (index == null) listOf(target) else same
        val at = index ?: 0
        when (kind) {
            MediaKind.IMAGE -> _viewer.value = ViewerRequest.Images(items, at)
            // A video ends the music (one sound at a time).
            MediaKind.VIDEO -> {
                MusicPlayer.current()?.exo?.pause()
                _viewer.value = ViewerRequest.Video(items, at)
            }
            MediaKind.AUDIO -> MusicPlayer.play(context, items, at)
        }
        return true
    }

    /** A file on the phone's storage; the other photos / songs of its folder come along. */
    fun openLocal(context: Context, entry: FileEntry): Boolean {
        val kind = MediaKind.of(entry.name) ?: return false
        if (!builtIn(context, kind)) return false
        val file = File(entry.path)
        val siblings = (file.parentFile?.listFiles()?.asList() ?: emptyList())
            .filter { it.isFile && !it.name.startsWith(".") && MediaKind.of(it.name) == kind }
            .sortedWith { a, b -> app.pliko.core.fs.Sorting.compareNames(a.name, b.name) }
            .map { MediaRef.local(it) }
        return open(context, MediaRef(entry.name, "local", entry.path, entry.size, entry.path), siblings)
    }

    /** A file that is only a local copy (vault, cache): just this one. */
    fun openFile(context: Context, file: File, name: String = file.name): Boolean =
        open(context, MediaRef(name, "local", file.absolutePath, file.length(), file.absolutePath))
}
