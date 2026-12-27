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

/**
 * Questions asked by file operations, one at a time. They are shown over every screen (TransferDialogHost):
 * an operation in the background may ask after the user has left the folder it was started in.
 */
object OperationQuestions {
    var conflict by mutableStateOf<ConflictRequest?>(null)
        private set
    var password by mutableStateOf<PasswordRequest?>(null)
        private set
    private val turn = kotlinx.coroutines.sync.Mutex()

    /** [key] is the operation asking: its progress dialog steps aside meanwhile. */
    suspend fun ask(request: ConflictRequest, key: Any): ConflictReply = asking(key) {
        conflict = request
        try { request.answer.await() } finally { conflict = null }
    }

    /** The password, or null when the user gave up. */
    suspend fun ask(request: PasswordRequest, key: Any): String? = asking(key) {
        password = request
        try { request.answer.await() } finally { password = null }
    }

    private suspend fun <T> asking(key: Any, block: suspend () -> T): T {
        turn.lock()
        app.pliko.transfer.Transfers.setAsking(true, key)
        try {
            return block()
        } finally {
            app.pliko.transfer.Transfers.setAsking(false, key)
            turn.unlock()
        }
    }
}
