package app.pliko.core.trash

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class TrashItem(
    val id: String,
    val name: String,
    val originalPath: String,
    /** Where the item physically sits while in the trash. */
    val trashPath: String,
    val isDirectory: Boolean,
    val size: Long,
    val deletedAt: Long,
)

/**
 * "Ostatnio usunięte": deleted items are moved (renamed, so it is instant) into a hidden
 * ".PlikoTrash" folder on the same storage volume and purged after [retentionDays].
 */
class Trash(
    private val indexFile: File,
    /** Returns the root of the storage volume that contains a path. */
    private val volumeRootOf: (String) -> String?,
    @Volatile var retentionDays: Int = 30,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var items: List<TrashItem> = load()

    private fun load(): List<TrashItem> = runCatching {
        json.decodeFromString<List<TrashItem>>(indexFile.readText())
    }.getOrDefault(emptyList())

    private fun save() {
        indexFile.parentFile?.mkdirs()
        val tmp = File(indexFile.path + ".tmp")
        tmp.writeText(json.encodeToString(items))
        if (!tmp.renameTo(indexFile)) {
            indexFile.delete()
            tmp.renameTo(indexFile)
        }
    }

    @Synchronized
    fun list(): List<TrashItem> {
        // Forget entries whose files vanished (e.g. SD card removed and wiped).
        val alive = items.filter { File(it.trashPath).exists() || volumeRootOf(it.originalPath)?.let { r -> !File(r).exists() } == true }
        if (alive.size != items.size) {
            items = alive
            save()
        }
        return items.sortedByDescending { it.deletedAt }
    }

    private fun trashDir(path: String): File? {
        val root = volumeRootOf(path) ?: return null
        return File(root, TRASH_DIR).also {
            it.mkdirs()
            File(it, ".nomedia").takeIf { n -> !n.exists() }?.createNewFile()
        }
    }

    private fun sizeOf(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf { sizeOf(it) } ?: 0 else f.length()

    /** Moves [file] into the trash. Returns false when that is not possible (caller deletes for real). */
    @Synchronized
    fun moveToTrash(file: File): Boolean {
        if (!file.exists()) return false
        val dir = trashDir(file.absolutePath) ?: return false
        if (file.absolutePath.startsWith(dir.absolutePath)) return false
        val id = UUID.randomUUID().toString()
        val target = File(dir, id)
        val size = sizeOf(file)
        if (!file.renameTo(target)) return false
        items = items + TrashItem(id, file.name, file.absolutePath, target.absolutePath, target.isDirectory, size, System.currentTimeMillis())
        save()
        return true
    }

    /** Restores an item; if the original name is taken, "name (1)" is used. Returns the new path. */
    @Synchronized
    fun restore(item: TrashItem): File? {
        val source = File(item.trashPath)
        if (!source.exists()) {
            items = items.filterNot { it.id == item.id }
            save()
            return null
        }
        val original = File(item.originalPath)
        original.parentFile?.mkdirs()
        var target = original
        var n = 1
        while (target.exists()) {
            val base = if (item.isDirectory) item.name else item.name.substringBeforeLast('.', item.name)
            val ext = if (item.isDirectory || !item.name.contains('.')) "" else "." + item.name.substringAfterLast('.')
            target = File(original.parentFile, "$base ($n)$ext")
            n++
        }
        if (!source.renameTo(target)) return null
        items = items.filterNot { it.id == item.id }
        save()
        return target
    }

    @Synchronized
    fun deleteForever(item: TrashItem) {
        File(item.trashPath).deleteRecursively()
        items = items.filterNot { it.id == item.id }
        save()
    }

    @Synchronized
    fun empty() {
        items.forEach { File(it.trashPath).deleteRecursively() }
        items = emptyList()
        save()
    }

    /**
     * "Empty" that feels instant: every item leaves the list right away and its file is moved
     * (a quick rename) into [PURGE_DIR] next to it. Returns what is left to delete, which the
     * caller does in the background with [deleteDetached]. Leftovers (the app was killed meanwhile)
     * are found again by [pendingPurge].
     */
    @Synchronized
    fun detachAll(): List<File> {
        val out = items.mapNotNull { item ->
            val f = File(item.trashPath)
            if (!f.exists()) return@mapNotNull null
            val purge = File(f.parentFile, PURGE_DIR).apply { mkdirs() }
            val target = File(purge, f.name)
            if (f.renameTo(target)) target else f
        }
        items = emptyList()
        save()
        return out
    }

    companion object {
        const val TRASH_DIR = ".PlikoTrash"
        const val PURGE_DIR = ".purge"

        /** Files still waiting in the purge folders of these volume roots. */
        fun pendingPurge(volumeRoots: List<String>): List<File> =
            volumeRoots.flatMap { File(File(it, TRASH_DIR), PURGE_DIR).listFiles()?.toList().orEmpty() }

        /** Number of files and folders under [roots], for a progress bar. */
        fun countEntries(roots: List<File>): Int = roots.sumOf { r -> r.walkBottomUp().count() }

        /** Deletes [roots] one entry at a time, reporting (done, total) every ~100 entries. */
        fun deleteDetached(roots: List<File>, total: Int = countEntries(roots), onProgress: (Int, Int) -> Unit = { _, _ -> }) {
            var done = 0
            for (r in roots) {
                r.walkBottomUp().forEach { f ->
                    f.delete()
                    done++
                    if (done % 100 == 0) onProgress(done, total)
                }
                r.parentFile?.takeIf { it.name == PURGE_DIR && it.list()?.isEmpty() == true }?.delete()
            }
            onProgress(total, total)
        }
    }

    /** Removes items older than the retention period. Returns how many were purged. */
    @Synchronized
    fun purgeExpired(now: Long = System.currentTimeMillis()): Int {
        val limit = now - retentionDays * 24L * 60 * 60 * 1000
        val (old, keep) = items.partition { it.deletedAt < limit }
        old.forEach { File(it.trashPath).deleteRecursively() }
        if (old.isNotEmpty()) {
            items = keep
            save()
        }
        return old.size
    }

    fun daysLeft(item: TrashItem, now: Long = System.currentTimeMillis()): Int {
        val left = item.deletedAt + retentionDays * 24L * 60 * 60 * 1000 - now
        return ((left + 24L * 60 * 60 * 1000 - 1) / (24L * 60 * 60 * 1000)).toInt().coerceAtLeast(0)
    }

}
