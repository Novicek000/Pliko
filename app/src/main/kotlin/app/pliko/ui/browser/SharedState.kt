package app.pliko.ui.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pliko.data.SourceRegistry

/**
 * One clipboard for the whole app: files copied in one window (a pane, an archive, another folder)
 * can be pasted in any other. An archive stays open while its files wait on the clipboard.
 */
object FileClipboard {
    var current by mutableStateOf<Clipboard?>(null)
        private set

    fun set(sources: SourceRegistry, value: Clipboard?) {
        val old = current
        if (old === value) return
        value?.let { sources.holdArchive(it.source.id) }
        current = value
        old?.let { sources.releaseArchive(it.source.id) }
    }
}

/**
 * Bumped after every finished file operation, so folders shown anywhere (also a screen the user
 * goes back to, e.g. after "Wypakuj tutaj") list the new files without leaving and re-entering.
 */
object FileChanges {
    var version by mutableIntStateOf(0)
        private set

    fun bump() { version++ }
}
