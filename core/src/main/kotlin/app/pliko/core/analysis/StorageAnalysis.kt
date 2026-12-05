package app.pliko.core.analysis

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileTypes
import app.pliko.core.fs.PathUtils
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

data class FolderSize(val path: String, val name: String, val size: Long, val files: Int)

data class StorageReport(
    val totalSize: Long,
    val fileCount: Int,
    val byType: Map<String, Long>,
    val largestFiles: List<FileEntry>,
    /** Direct children of the root with their recursive sizes, biggest first. */
    val topFolders: List<FolderSize>,
    /** All folders with their sizes (for drilling down), keyed by path. */
    val folderSizes: Map<String, FolderSize>,
    val allFiles: List<FileEntry>,
)

data class DuplicateGroup(val size: Long, val files: List<FileEntry>) {
    /** Bytes that could be freed by keeping only one copy. */
    val wasted: Long get() = size * (files.size - 1)
}

class StorageAnalyzer {

    suspend fun scan(source: FileSource, root: String, includeHidden: Boolean = true, onProgress: (Int) -> Unit = {}): StorageReport {
        val files = mutableListOf<FileEntry>()
        val folderSizes = HashMap<String, Long>()
        val folderCounts = HashMap<String, Int>()
        val ctx = coroutineContext
        fun walk(dir: String, depth: Int) {
            if (depth > 64) return
            val children = runCatching { source.list(dir) }.getOrDefault(emptyList())
            for (c in children) {
                ctx.ensureActive()
                if (!includeHidden && c.isHidden) continue
                if (c.isDirectory) {
                    walk(c.path, depth + 1)
                } else {
                    files += c
                    if (files.size % 500 == 0) onProgress(files.size)
                    // Add the size to every ancestor up to the root.
                    var p: String? = PathUtils.parent(c.path)
                    while (p != null && PathUtils.isSameOrDescendant(root, p)) {
                        folderSizes[p] = (folderSizes[p] ?: 0) + c.size
                        folderCounts[p] = (folderCounts[p] ?: 0) + 1
                        if (PathUtils.normalize(p) == PathUtils.normalize(root)) break
                        p = PathUtils.parent(p)
                    }
                }
            }
            folderSizes.putIfAbsent(dir, 0)
        }
        walk(PathUtils.normalize(root), 0)
        val byType = files.groupBy { FileTypes.kindOfExtension(it.extension).name }.mapValues { (_, v) -> v.sumOf { it.size } }
        val sizes = folderSizes.mapValues { (p, s) -> FolderSize(p, PathUtils.name(p), s, folderCounts[p] ?: 0) }
        val top = sizes.values.filter { PathUtils.parent(it.path) == PathUtils.normalize(root) }.sortedByDescending { it.size }
        return StorageReport(
            totalSize = files.sumOf { it.size },
            fileCount = files.size,
            byType = byType,
            largestFiles = files.sortedByDescending { it.size }.take(100),
            topFolders = top,
            folderSizes = sizes,
            allFiles = files,
        )
    }

    /**
     * Finds identical files: same size → same hash of the first 64 KiB → same full SHA-256.
     * Empty files are ignored.
     */
    suspend fun duplicates(source: FileSource, files: List<FileEntry>, minSize: Long = 1, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        val ctx = coroutineContext
        val bySize = files.filter { !it.isDirectory && it.size >= minSize.coerceAtLeast(1) }.groupBy { it.size }.filter { it.value.size > 1 }
        val candidates = bySize.values.sumOf { it.size }
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, same) in bySize) {
            val byHead = same.groupBy { f ->
                ctx.ensureActive()
                runCatching { hash(source, f, 64 * 1024) }.getOrNull()
            }.filterKeys { it != null }.values.filter { it.size > 1 }
            for (group in byHead) {
                val byFull = if (size <= 64 * 1024) mapOf("same" to group) else group.groupBy { f ->
                    ctx.ensureActive()
                    runCatching { hash(source, f, Long.MAX_VALUE) }.getOrNull()
                }.filterKeys { it != null }
                byFull.values.filter { it.size > 1 }.forEach { groups += DuplicateGroup(size, it.sortedBy { f -> f.path }) }
            }
            done += same.size
            onProgress(done, candidates)
        }
        return groups.sortedByDescending { it.wasted }
    }

    private fun hash(source: FileSource, f: FileEntry, limit: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        source.openInput(f.path).use { input ->
            val buf = ByteArray(128 * 1024)
            var left = limit
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n)
                left -= n
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
