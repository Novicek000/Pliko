package app.pliko.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's own GitHub token for update checks. Without one GitHub counts requests per IP address (60 an hour, shared
 * by everyone behind it) and answers 403 above that; with one Pliko gets a limit of its own.
 * Kept encrypted ([SecretBox]) and sent only to api.github.com.
 */
class GithubToken(private val prefs: SharedPreferences) {
    enum class State { NONE, ACTIVE, /** GitHub no longer accepts it: expired or deleted. */ REJECTED }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun read() = when {
        prefs.getString(KEY, null) == null -> State.NONE
        prefs.getBoolean(KEY_REJECTED, false) -> State.REJECTED
        else -> State.ACTIVE
    }

    /** The token, or null. Uses Android Keystore: not for the main thread. */
    fun value(): String? {
        val stored = prefs.getString(KEY, null) ?: return null
        val plain = SecretBox.decrypt(stored)
        // Restored from a backup of another phone: the key stayed there, so the text can't be read any more.
        if (plain.isEmpty()) remove()
        return plain.ifEmpty { null }
    }

    @Synchronized
    fun save(token: String) {
        prefs.edit().putString(KEY, SecretBox.encrypt(token)).remove(KEY_REJECTED).apply()
        _state.value = read()
    }

    /** What GitHub said about [checked]. Ignored when another token was saved meanwhile. Uses Android Keystore like [value]. */
    @Synchronized
    fun markRejected(rejected: Boolean, checked: String) {
        if (value() != checked) return
        if (prefs.getString(KEY, null) == null || prefs.getBoolean(KEY_REJECTED, false) == rejected) return
        prefs.edit().putBoolean(KEY_REJECTED, rejected).apply()
        _state.value = read()
    }

    @Synchronized
    fun remove() {
        prefs.edit().remove(KEY).remove(KEY_REJECTED).apply()
        _state.value = read()
    }

    companion object {
        private const val KEY = "github_token"
        private const val KEY_REJECTED = "github_token_rejected"
        private val SHAPE = Regex("[A-Za-z0-9_]{20,255}")

        /** Pasted text without spaces and line breaks. */
        fun clean(text: String) = text.filterNot { it.isWhitespace() }

        /** Whether [token] can be a GitHub token at all (ghp_…, github_pat_…, or the old 40 hex digits). */
        fun plausible(token: String) = SHAPE.matches(token)
    }
}

sealed interface TokenCheck {
    /** [left] of [limit] requests remain in this hour. */
    data class Works(val left: Int, val limit: Int) : TokenCheck
    data object Invalid : TokenCheck
    data class Failed(val message: String) : TokenCheck
}
