package app.pliko.transfer

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.pliko.ui.browser.ByteCount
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
    /** String resource of [title], for the in-app progress dialog's icon. */
    val titleRes: Int = 0,
    /** Estimated time left in ms (null until known). */
    val remainingMs: Long? = null,
    /** elapsedRealtime when the operation began. */
    val startedAt: Long = android.os.SystemClock.elapsedRealtime(),
    /** Bytes unpacked so far (extracting only). */
    val bytes: ByteCount? = null,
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

    private val _hidden = MutableStateFlow(false)
    /** True after the small bar was swiped away: progress shows only in the notification. */
    val hidden: StateFlow<Boolean> = _hidden

    /** Swiping the small bar away: the operation keeps running, shown only in the notification. */
    fun hide() { _hidden.value = true }

    /** Tapping the small bar or the notification shows the full progress dialog again. */
    fun bringToFront() { _background.value = false; _hidden.value = false }

    private val _asking = MutableStateFlow(false)
    /** True while the operation waits for an answer (e.g. "already exists"): the progress dialog must not cover it. */
    val asking: StateFlow<Boolean> = _asking

    fun setAsking(value: Boolean) { _asking.value = value }

    @Volatile private var cancelAction: (() -> Unit)? = null
    @Volatile private var lastMessage: String? = null
    private var nextId = 1L
    private val eta = app.pliko.core.progress.Eta()

    /** Reports progress. Starts the notification service for a new operation. */
    @Synchronized
    fun update(context: Context, title: String, currentName: String, fraction: Float?, titleRes: Int = 0, bytes: ByteCount? = null, onCancel: () -> Unit) {
        val current = _state.value
        cancelAction = onCancel
        if (current == null || current.finished) {
            lastMessage = null
            _background.value = false
            _hidden.value = false
            eta.reset()
            _state.value = TransferState(nextId++, title, currentName, fraction, titleRes = titleRes, remainingMs = eta.update(fraction), bytes = bytes)
            if (enabled(context)) {
                runCatching { ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java)) }
            }
        } else {
            // A new phase (compressing, then testing, then deleting) has its own speed.
            if (titleRes != current.titleRes || title != current.title) eta.reset()
            _state.value = current.copy(title = title, currentName = currentName, fraction = fraction, titleRes = titleRes, remainingMs = eta.update(fraction), bytes = bytes)
        }
    }

    /** Remembers the message the operation ends with (the same text as its toast). */
    fun message(text: String) {
        if (_state.value?.finished == false) lastMessage = text
    }

    /** When the last operation ended (elapsedRealtime), for "back to home after an hour idle". */
    @Volatile var lastEndedAt = 0L
        private set

    /** True while an operation (copy, move, delete, compress...) is running. */
    val busy: Boolean get() = _state.value?.finished == false

    @Synchronized
    fun finish() {
        val current = _state.value ?: return
        if (current.finished) return
        lastEndedAt = android.os.SystemClock.elapsedRealtime()
        cancelAction = null
        _asking.value = false
        _background.value = false
        _hidden.value = false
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
