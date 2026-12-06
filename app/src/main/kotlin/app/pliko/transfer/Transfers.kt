package app.pliko.transfer

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A file operation that is running right now (copy, move, delete, compress, extract...). */
data class TransferState(
    val id: Long,
    val title: String,
    val currentName: String,
    val fraction: Float?,
    val finished: Boolean = false,
    /** Message shown after the operation ended ("Skopiowano", an error...). */
    val result: String? = null,
)

/**
 * Bridges running file operations to [TransferService], which shows their progress
 * in a notification and keeps the app alive while they run in the background.
 */
object Transfers {
    private val _state = MutableStateFlow<TransferState?>(null)
    val state: StateFlow<TransferState?> = _state

    private val _background = MutableStateFlow(false)
    /** True after "W tle": the operation dialog is hidden and a small bar shows progress on every screen. */
    val background: StateFlow<Boolean> = _background

    fun sendToBackground() { _background.value = true }

    /** Tapping the small bar shows the full progress dialog again. */
    fun bringToFront() { _background.value = false }

    @Volatile private var cancelAction: (() -> Unit)? = null
    @Volatile private var lastMessage: String? = null
    private var nextId = 1L

    /** Reports progress. Starts the notification service for a new operation. */
    @Synchronized
    fun update(context: Context, title: String, currentName: String, fraction: Float?, onCancel: () -> Unit) {
        val current = _state.value
        cancelAction = onCancel
        if (current == null || current.finished) {
            lastMessage = null
            _background.value = false
            _state.value = TransferState(nextId++, title, currentName, fraction)
            if (enabled(context)) {
                runCatching { ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java)) }
            }
        } else {
            _state.value = current.copy(title = title, currentName = currentName, fraction = fraction)
        }
    }

    /** Remembers the message the operation ends with (the same text as its toast). */
    fun message(text: String) {
        if (_state.value?.finished == false) lastMessage = text
    }

    @Synchronized
    fun finish() {
        val current = _state.value ?: return
        if (current.finished) return
        cancelAction = null
        _background.value = false
        _state.value = current.copy(finished = true, result = lastMessage)
    }

    fun cancel() {
        cancelAction?.invoke()
    }

    private fun enabled(context: Context): Boolean {
        val app = context.applicationContext as? app.pliko.PlikoApplication ?: return true
        return app.container.settings.current.transferNotifications
    }
}
