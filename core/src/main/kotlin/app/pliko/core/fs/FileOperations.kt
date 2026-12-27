package app.pliko.core.fs

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** What to do when the destination already has an item with the same name. */
enum class ConflictChoice { REPLACE, KEEP_BOTH, SKIP }

data class Progress(
    val currentName: String,
    val doneBytes: Long,
    /** 0 when unknown. */
    val totalBytes: Long,
    val doneItems: Int,
    val totalItems: Int,
    /** How far the operation is (0..1), or null when unknown. */
    val fraction: Float? = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceAtMost(1f) else null,
)

data class OperationResult(
    val succeeded: Int,
    val skipped: Int,
    val failed: List<Pair<String, String>>,
    /** The items that were copied or moved (not the skipped and failed ones). */
    val done: List<FileEntry> = emptyList(),
)

/**
 * Copy / move / delete between any two [FileSource]s by streaming.
 * Cancellation is cooperative through the calling coroutine.
 */
class FileOperations(
    private val bufferSize: Int = 256 * 1024,
) {
    class InvalidTargetException(message: String) : Exception(message)

    suspend fun copy(
        from: FileSource,
        items: List<FileEntry>,
        to: FileSource,
        targetDir: String,
        onConflict: suspend (FileEntry) -> ConflictChoice,
        onProgress: (Progress) -> Unit = {},
        deleteSource: Boolean = false,
        /** Name typed by the user for [ConflictChoice.KEEP_BOTH] ("Zmień nazwę"); null = automatic "name (1)". */
        chosenName: (FileEntry) -> String? = { null },
    ): OperationResult {
        if (from === to || from.id == to.id) {
            for (item in items) {
                if (item.isDirectory && PathUtils.isSameOrDescendant(item.path, targetDir)) {
                    throw InvalidTargetException("Target is inside source: ${item.name}")
                }
            }
        }
        val totalBytes = items.sumOf { measure(from, it) }
        val totalItems = items.size
        var doneBytes = 0L
        var succeeded = 0
        var skipped = 0
        val failed = mutableListOf<Pair<String, String>>()
        val finished = mutableListOf<FileEntry>()

        items.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
            try {
                var name = item.name
                val existing = to.stat(PathUtils.join(targetDir, name))
                if (existing != null) {
                    val sameItem = (from.id == to.id) && PathUtils.normalize(existing.path) == PathUtils.normalize(item.path)
                    val choice = if (sameItem) ConflictChoice.KEEP_BOTH else onConflict(item)
                    when (choice) {
                        ConflictChoice.SKIP -> {
                            skipped++
                            doneBytes += measure(from, item)
                            return@forEachIndexed
                        }
                        ConflictChoice.KEEP_BOTH -> {
                            val wanted = chosenName(item)?.trim()?.takeIf { it.isNotEmpty() && '/' !in it } ?: name
                            name = FileNames.uniqueName(wanted, item.isDirectory) {
                                to.exists(PathUtils.join(targetDir, it))
                            }
                        }
                        ConflictChoice.REPLACE -> to.delete(existing.path)
                    }
                }
                val movedFast = deleteSource && (from.id == to.id) && from.moveWithin(item.path, targetDir, name)
                if (movedFast) {
                    doneBytes += measure(from, item.copy(path = PathUtils.join(targetDir, name)))
                } else {
                    copyRecursive(from, item, to, PathUtils.join(targetDir, name)) { bytes ->
                        doneBytes += bytes
                        onProgress(Progress(item.name, doneBytes, totalBytes, index, totalItems))
                    }
                    if (deleteSource) from.delete(item.path)
                }
                succeeded++
                finished += item
                onProgress(Progress(item.name, doneBytes, totalBytes, index + 1, totalItems))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += item.name to (e.message ?: e.javaClass.simpleName)
            }
        }
        return OperationResult(succeeded, skipped, failed, finished)
    }

    suspend fun delete(source: FileSource, items: List<FileEntry>, onItem: (index: Int, entry: FileEntry) -> Unit = { _, _ -> }): OperationResult {
        var ok = 0
        val failed = mutableListOf<Pair<String, String>>()
        for ((index, item) in items.withIndex()) {
            coroutineContext.ensureActive()
            onItem(index, item)
            try {
                source.delete(item.path)
                ok++
            } catch (e: Exception) {
                failed += item.name to (e.message ?: e.javaClass.simpleName)
            }
        }
        return OperationResult(ok, 0, failed)
    }

    private fun measure(source: FileSource, entry: FileEntry): Long =
        if (!entry.isDirectory) entry.size.coerceAtLeast(0)
        else runCatching { source.list(entry.path).sumOf { measure(source, it) } }.getOrDefault(0L)

    private suspend fun copyRecursive(
        from: FileSource,
        entry: FileEntry,
        to: FileSource,
        targetPath: String,
        onBytes: (Long) -> Unit,
    ) {
        coroutineContext.ensureActive()
        if (entry.isDirectory) {
            if (!to.exists(targetPath)) to.createDirectory(targetPath)
            for (child in from.list(entry.path)) {
                copyRecursive(from, child, to, PathUtils.join(targetPath, child.name), onBytes)
            }
        } else if (!to.addLater(targetPath, entry) { from.openInput(entry.path) }) {
            val buffer = ByteArray(bufferSize)
            from.openInput(entry.path).use { input ->
                to.openOutput(targetPath).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        onBytes(read.toLong())
                    }
                }
            }
        }
    }
}
