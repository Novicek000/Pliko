package app.pliko.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class Tag(
    val id: String,
    val name: String,
    /** Built-in tags store a key so the name follows the app language. */
    val builtInKey: String? = null,
    val pinned: Boolean = false,
    val files: List<String> = emptyList(),
)

/** Tags ("Znacznik") stored as a small JSON file in app storage. */
class TagsRepository(context: Context) {
    private val file = File(context.filesDir, "tags.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val mutex = Mutex()
    private val _tags = MutableStateFlow<List<Tag>>(emptyList())
    val tags: StateFlow<List<Tag>> = _tags.asStateFlow()
    private var loaded = false

    suspend fun load() = mutex.withLock {
        if (loaded) return@withLock
        _tags.value = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<List<Tag>>(file.readText()) }.getOrNull()
        } ?: defaults()
        loaded = true
    }

    private fun defaults() = listOf("important", "work", "study", "private").map {
        Tag(id = it, name = "", builtInKey = it, pinned = it == "important")
    }

    private suspend fun update(block: (List<Tag>) -> List<Tag>) {
        load()
        mutex.withLock {
            val next = block(_tags.value)
            _tags.value = next
            withContext(Dispatchers.IO) {
                val tmp = File(file.parentFile, "tags.json.tmp")
                tmp.writeText(json.encodeToString(next))
                tmp.renameTo(file)
            }
        }
    }

    suspend fun create(name: String) = update { it + Tag(UUID.randomUUID().toString(), name.trim()) }
    suspend fun rename(id: String, name: String) = update { l -> l.map { if (it.id == id) it.copy(name = name.trim(), builtInKey = null) else it } }
    suspend fun delete(id: String) = update { l -> l.filterNot { it.id == id } }
    suspend fun togglePin(id: String) = update { l -> l.map { if (it.id == id) it.copy(pinned = !it.pinned) else it } }
    suspend fun addFiles(id: String, paths: List<String>) = update { l ->
        l.map { if (it.id == id) it.copy(files = (it.files + paths).distinct()) else it }
    }
    suspend fun removeFiles(id: String, paths: Collection<String>) = update { l ->
        l.map { if (it.id == id) it.copy(files = it.files - paths.toSet()) else it }
    }
    /** Forget a deleted file (and everything below a deleted folder). */
    suspend fun pathRemoved(path: String) = update { l ->
        l.map { t -> if (t.files.none { it == path || it.startsWith("$path/") }) t else t.copy(files = t.files.filterNot { it == path || it.startsWith("$path/") }) }
    }

    /** Keep tags pointing at a file after it was renamed or moved inside Pliko. */
    suspend fun pathChanged(old: String, new: String) = update { l ->
        l.map { t ->
            if (t.files.none { it == old || it.startsWith("$old/") }) t
            else t.copy(files = t.files.map { p -> if (p == old) new else if (p.startsWith("$old/")) new + p.removePrefix(old) else p })
        }
    }
}
