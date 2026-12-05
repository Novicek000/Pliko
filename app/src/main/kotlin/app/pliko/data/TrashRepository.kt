package app.pliko.data

import android.content.Context
import app.pliko.core.trash.Trash
import app.pliko.core.trash.TrashItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** "Ostatnio usunięte" for local storage. */
class TrashRepository(context: Context) {
    private val storage = StorageRepository(context)
    private val trash = Trash(File(context.filesDir, "trash.json"), ::volumeRoot)
    private val _items = MutableStateFlow<List<TrashItem>>(emptyList())
    val items: StateFlow<List<TrashItem>> = _items

    private fun volumeRoot(path: String): String? =
        runCatching { storage.volumes() }.getOrDefault(emptyList())
            .map { it.path }
            .filter { path == it || path.startsWith("$it/") }
            .maxByOrNull { it.length }

    fun refresh(): List<TrashItem> = trash.list().also { _items.value = it }

    /** Returns false when the file could not be moved to the trash. */
    fun moveToTrash(path: String): Boolean = trash.moveToTrash(File(path)).also { refresh() }

    fun restore(item: TrashItem): File? = trash.restore(item).also { refresh() }
    fun deleteForever(item: TrashItem) = trash.deleteForever(item).also { refresh() }
    fun empty() = trash.empty().also { refresh() }
    fun purgeExpired(): Int = trash.purgeExpired().also { refresh() }
    fun daysLeft(item: TrashItem) = trash.daysLeft(item)

    /** How long items stay in "Ostatnio usunięte" (Settings: 1–90 days). */
    var retentionDays: Int
        get() = trash.retentionDays
        set(v) { trash.retentionDays = v }
}
