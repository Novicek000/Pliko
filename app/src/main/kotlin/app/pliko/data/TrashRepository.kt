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

    private fun volume(path: String): StorageVolumeInfo? =
        runCatching { storage.volumes() }.getOrDefault(emptyList())
            .filter { path == it.path || path.startsWith(it.path + "/") }
            .maxByOrNull { it.path.length }

    private fun volumeRoot(path: String): String? = volume(path)?.path

    /** Only the phone's memory and memory cards have a trash. What is deleted from a USB drive should free its space at once. */
    fun accepts(path: String): Boolean = volume(path)?.isUsb == false

    /** One at a time: a slower thread (the clean-up at start) must not publish its older list over a newer one. */
    @Synchronized
    fun refresh(): List<TrashItem> = trash.list().also { _items.value = it }

    /** Returns false when the file could not be moved to the trash (or does not belong there, see [accepts]). */
    fun moveToTrash(path: String): Boolean = accepts(path) && trash.moveToTrash(File(path)).also { refresh() }

    fun restore(item: TrashItem): File? = trash.restore(item).also { refresh() }
    fun deleteForever(item: TrashItem) = trash.deleteForever(item).also { refresh() }
    fun empty() = trash.empty().also { refresh() }

    /** "Empty" button: the list is empty at once, the files are deleted by [app.pliko.transfer.TrashEmptyService]. */
    fun emptyInBackground(context: Context) {
        trash.detachAll()
        refresh()
        app.pliko.transfer.TrashEmptyService.start(context)
    }

    /** Files of emptied trashes not deleted yet (also leftovers after the app was killed). */
    fun pendingPurge(): List<File> =
        Trash.pendingPurge(runCatching { storage.volumes() }.getOrDefault(emptyList()).map { it.path })
    fun purgeExpired(): Int = trash.purgeExpired().also {
        refresh()
        // Finish an emptying that was interrupted (app killed while deleting).
        pendingPurge().takeIf { p -> p.isNotEmpty() }?.let { p -> Trash.deleteDetached(p) }
    }
    fun daysLeft(item: TrashItem) = trash.daysLeft(item)

    /** How long items stay in "Ostatnio usunięte" (Settings: 1–90 days). */
    var retentionDays: Int
        get() = trash.retentionDays
        set(v) { trash.retentionDays = v }
}
