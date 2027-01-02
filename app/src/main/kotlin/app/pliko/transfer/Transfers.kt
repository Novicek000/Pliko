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
 *
 * Several operations can run at once, each told apart by its key. The newest one that was not sent to the
 * background shows its dialog; the others keep their small bars and stay where the user put them.
 */
object Transfers {
    /** Operation of callers that never run more than one. */
    private val SINGLE = Any()

    private class Op(var state: TransferState, var cancel: () -> Unit) {
        var background = false
        var hidden = false
        var message: String? = null
        val eta = app.pliko.core.progress.Eta()
    }

    private val ops = LinkedHashMap<Any, Op>()
    private var last: TransferState? = null
    private val ended = ArrayDeque<TransferState>()
    private val askingKeys = HashSet<Any>()

    private val _state = MutableStateFlow<TransferState?>(null)
    /** The operation in the dialog, else the newest one in the background, else the last one that ended. */
    val state: StateFlow<TransferState?> = _state

    private val _front = MutableStateFlow<TransferState?>(null)
    /** The operation whose dialog is open. */
    val front: StateFlow<TransferState?> = _front

    private val _bars = MutableStateFlow<List<TransferState>>(emptyList())
    /** Operations sent to the background with "W tle": a small bar each, on every screen. */
    val bars: StateFlow<List<TransferState>> = _bars

    private val _background = MutableStateFlow(false)
    /** True when [state] was sent to the background. */
    val background: StateFlow<Boolean> = _background

    private val _hidden = MutableStateFlow(false)
    /** True when the small bar of [state] was swiped away: progress shows only in the notification. */
    val hidden: StateFlow<Boolean> = _hidden

    private val _asking = MutableStateFlow(false)
    /** True while an operation waits for an answer (e.g. "already exists"): the progress dialog must not cover it. */
    val asking: StateFlow<Boolean> = _asking

    private fun publish() {
        val shown = ops.values.lastOrNull { !it.background } ?: ops.values.lastOrNull()
        _bars.value = ops.values.filter { it.background && !it.hidden }.map { it.state }
        _background.value = shown?.background == true
        _hidden.value = shown?.hidden == true
        _front.value = shown?.takeIf { !it.background }?.state
        _state.value = shown?.state ?: last
    }

    /** The operation with this [TransferState.id], or the one in [state]. */
    private fun find(id: Long?): Op? = when {
        id != null -> ops.values.firstOrNull { it.state.id == id }
        else -> ops.values.lastOrNull { !it.background } ?: ops.values.lastOrNull()
    }

    @Synchronized
    fun sendToBackground(id: Long? = null) {
        find(id)?.background = true
        publish()
    }

    /** True when the operation with this key was sent to the background. */
    @Synchronized
    fun inBackground(key: Any): Boolean = ops[key]?.background == true

    /** Swiping the small bar away: the operation keeps running, shown only in the notification. */
    @Synchronized
    fun hide(id: Long? = null) {
        find(id)?.hidden = true
        publish()
    }

    /** Tapping the small bar or the notification shows the full progress dialog again. */
    @Synchronized
    fun bringToFront(id: Long? = null) {
        val op = find(id) ?: return
        op.background = false
        op.hidden = false
        // The newest is the one shown.
        val key = ops.entries.first { it.value === op }.key
        ops.remove(key)
        ops[key] = op
        publish()
    }

    @Synchronized
    fun setAsking(value: Boolean, key: Any = SINGLE) {
        if (value) askingKeys += key else askingKeys -= key
        _asking.value = askingKeys.isNotEmpty()
    }

    private var nextId = 1L

    /** Reports progress. Starts the notification service for a new operation. */
    @Synchronized
    fun update(context: Context, title: String, currentName: String, fraction: Float?, titleRes: Int = 0, bytes: ByteCount? = null, key: Any = SINGLE, onCancel: () -> Unit) {
        val op = ops[key]
        if (op == null) {
            val new = Op(TransferState(nextId++, title, currentName, fraction, titleRes = titleRes, bytes = bytes), onCancel)
            new.state = new.state.copy(remainingMs = new.eta.update(fraction))
            ops[key] = new
            publish()
            if (enabled(context)) {
                runCatching { ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java)) }
            }
        } else {
            val current = op.state
            op.cancel = onCancel
            // A new phase (compressing, then testing, then deleting) has its own speed.
            if (titleRes != current.titleRes || title != current.title) op.eta.reset()
            op.state = current.copy(title = title, currentName = currentName, fraction = fraction, titleRes = titleRes, remainingMs = op.eta.update(fraction), bytes = bytes)
            publish()
        }
    }

    /** Remembers the message the operation ends with (the same text as its toast). */
    @Synchronized
    fun message(text: String, key: Any = SINGLE) {
        ops[key]?.message = text
    }

    /** When the last operation ended (elapsedRealtime), for "back to home after an hour idle". */
    @Volatile var lastEndedAt = 0L
        private set

    /** True while an operation (copy, move, delete, compress...) is running. */
    val busy: Boolean @Synchronized get() = ops.isNotEmpty()

    @Synchronized
    fun finish(key: Any = SINGLE) {
        val op = ops.remove(key) ?: return
        lastEndedAt = android.os.SystemClock.elapsedRealtime()
        setAsking(false, key)
        last = op.state.copy(finished = true, result = op.message).also { ended.addLast(it) }
        while (ended.size > 20) ended.removeFirst()
        publish()
    }

    /** Operations that ended since the last call, for their notifications. */
    @Synchronized
    fun takeEnded(): List<TransferState> = ended.toList().also { ended.clear() }

    fun cancel(id: Long? = null) {
        val action = synchronized(this) { find(id)?.cancel }
        action?.invoke()
    }

    private fun enabled(context: Context): Boolean {
        val app = context.applicationContext as? app.pliko.PlikoApplication ?: return true
        return app.container.settings.current.transferNotifications
    }
}
