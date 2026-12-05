package app.pliko.core.sync

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlin.coroutines.coroutineContext

@Serializable
enum class SyncMode {
    /** Phone → server: copies new and changed files to the server. */
    UPLOAD,
    /** Server → phone. */
    DOWNLOAD,
    /** Both ways; deletions are propagated, the newer file wins a conflict. */
    TWO_WAY,
}

@Serializable
data class FileState(val size: Long, val modified: Long, val dir: Boolean)

/** What both sides looked like after the last successful sync (relative path → state). */
@Serializable
data class SyncSnapshot(val local: Map<String, FileState> = emptyMap(), val remote: Map<String, FileState> = emptyMap())

data class SyncStats(
    var uploaded: Int = 0,
    var downloaded: Int = 0,
    var deletedLocal: Int = 0,
    var deletedRemote: Int = 0,
    var conflicts: Int = 0,
    val errors: MutableList<String> = mutableListOf(),
)

class SyncResult(val snapshot: SyncSnapshot, val stats: SyncStats)

/**
 * Folder synchronisation between any two FileSources. Changes are detected against the snapshot
 * of the previous run, so deletions can be told apart from new files.
 */
class SyncEngine {

    private fun scan(source: FileSource, root: String): Map<String, FileState> {
        val out = HashMap<String, FileState>()
        fun walk(dir: String) {
            for (e in source.list(dir)) {
                val rel = relative(root, e.path)
                if (e.name == ".PlikoTrash" || e.name == ".pliko-sync") continue
                out[rel] = FileState(if (e.isDirectory) 0 else e.size, if (e.isDirectory) 0 else e.lastModified, e.isDirectory)
                if (e.isDirectory) walk(e.path)
            }
        }
        if (source.stat(root) == null) source.createDirectory(root)
        walk(root)
        return out
    }

    private fun relative(root: String, path: String): String {
        val r = PathUtils.normalize(root)
        return PathUtils.normalize(PathUtils.normalize(path).removePrefix(if (r == "/") "" else r))
    }

    /** Equal enough: same size and mtime within 2 s (FAT/FTP precision). */
    private fun same(a: FileState?, b: FileState?): Boolean {
        if (a == null || b == null) return a == b
        if (a.dir != b.dir) return false
        if (a.dir) return true
        return a.size == b.size && kotlin.math.abs(a.modified - b.modified) <= 2000
    }

    suspend fun sync(
        local: FileSource,
        localRoot: String,
        remote: FileSource,
        remoteRoot: String,
        mode: SyncMode,
        previous: SyncSnapshot?,
        deleteExtras: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): SyncResult {
        val stats = SyncStats()
        val l = scan(local, localRoot)
        val r = scan(remote, remoteRoot)
        val prev = previous ?: SyncSnapshot()
        val paths = (l.keys + r.keys + prev.local.keys + prev.remote.keys).toSortedSet()

        fun lp(rel: String) = PathUtils.join(localRoot, rel)
        fun rp(rel: String) = PathUtils.join(remoteRoot, rel)

        val ctx = coroutineContext
        // Directories first (sorted order puts parents before children), files after.
        for (rel in paths) {
            ctx.ensureActive()
            val L = l[rel]
            val R = r[rel]
            val pL = prev.local[rel]
            val pR = prev.remote[rel]
            val localChanged = !same(L, pL)
            val remoteChanged = !same(R, pR)
            try {
                when (mode) {
                    SyncMode.UPLOAD -> when {
                        L == null && R != null && deleteExtras && (pR == null || !remoteChanged || previous == null) -> {
                            if (remote.stat(rp(rel)) != null) { remote.delete(rp(rel)); stats.deletedRemote++ }
                        }
                        L != null && L.dir && R == null -> remote.createDirectory(rp(rel))
                        L != null && !L.dir && (R == null || R.dir || (localChanged && !same(L, R)) || (previous == null && L.size != R.size)) -> {
                            onProgress(rel); copy(local, lp(rel), remote, rp(rel), L.modified); stats.uploaded++
                        }
                    }
                    SyncMode.DOWNLOAD -> when {
                        R == null && L != null && deleteExtras -> {
                            if (local.stat(lp(rel)) != null) { local.delete(lp(rel)); stats.deletedLocal++ }
                        }
                        R != null && R.dir && L == null -> local.createDirectory(lp(rel))
                        R != null && !R.dir && (L == null || L.dir || (remoteChanged && !same(L, R)) || (previous == null && L.size != R.size)) -> {
                            onProgress(rel); copy(remote, rp(rel), local, lp(rel), R.modified); stats.downloaded++
                        }
                    }
                    SyncMode.TWO_WAY -> twoWay(rel, L, R, pL, pR, localChanged, remoteChanged, local, remote, ::lp, ::rp, stats, onProgress)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stats.errors += "$rel: ${e.message}"
            }
        }
        // The new snapshot is what is actually there now.
        val snapshot = SyncSnapshot(scan(local, localRoot), scan(remote, remoteRoot))
        return SyncResult(snapshot, stats)
    }

    private fun twoWay(
        rel: String, L: FileState?, R: FileState?, pL: FileState?, pR: FileState?,
        localChanged: Boolean, remoteChanged: Boolean,
        local: FileSource, remote: FileSource, lp: (String) -> String, rp: (String) -> String,
        stats: SyncStats, onProgress: (String) -> Unit,
    ) {
        when {
            L == null && R == null -> Unit
            // Deleted on one side and untouched on the other: delete there too.
            L == null && pL != null && !remoteChanged -> {
                if (remote.stat(rp(rel)) != null) { remote.delete(rp(rel)); stats.deletedRemote++ }
            }
            R == null && pR != null && !localChanged -> {
                if (local.stat(lp(rel)) != null) { local.delete(lp(rel)); stats.deletedLocal++ }
            }
            L != null && R == null -> {
                if (L.dir) remote.createDirectory(rp(rel)) else { onProgress(rel); copy(local, lp(rel), remote, rp(rel), L.modified); stats.uploaded++ }
            }
            R != null && L == null -> {
                if (R.dir) local.createDirectory(lp(rel)) else { onProgress(rel); copy(remote, rp(rel), local, lp(rel), R.modified); stats.downloaded++ }
            }
            L != null && R != null -> {
                if (L.dir || R.dir) return
                if (!localChanged && !remoteChanged) return
                if (localChanged && !remoteChanged) {
                    onProgress(rel); copy(local, lp(rel), remote, rp(rel), L.modified); stats.uploaded++
                } else if (remoteChanged && !localChanged) {
                    onProgress(rel); copy(remote, rp(rel), local, lp(rel), R.modified); stats.downloaded++
                } else if (L.size != R.size || kotlin.math.abs(L.modified - R.modified) > 2000) {
                    // Both changed: newer wins, the other version is kept as "name (konflikt).ext".
                    stats.conflicts++
                    val name = PathUtils.name(rel)
                    val dot = name.lastIndexOf('.')
                    val conflictName = if (dot > 0) name.substring(0, dot) + " (konflikt)" + name.substring(dot) else "$name (konflikt)"
                    val parent = PathUtils.parent(rel) ?: "/"
                    if (L.modified >= R.modified) {
                        copy(remote, rp(rel), local, lp(PathUtils.join(parent, conflictName)), R.modified)
                        copy(local, lp(rel), remote, rp(rel), L.modified); stats.uploaded++
                    } else {
                        copy(local, lp(rel), remote, rp(PathUtils.join(parent, conflictName)), L.modified)
                        copy(remote, rp(rel), local, lp(rel), R.modified); stats.downloaded++
                    }
                }
            }
        }
    }

    private fun copy(from: FileSource, fromPath: String, to: FileSource, toPath: String, modified: Long) {
        PathUtils.parent(toPath)?.let { ensureDir(to, it) }
        from.openInput(fromPath).use { input -> to.openOutput(toPath).use { input.copyTo(it, 128 * 1024) } }
        if (modified > 0) runCatching { to.setLastModified(toPath, modified) }
    }

    private fun ensureDir(source: FileSource, dir: String) {
        if (source.stat(dir) != null) return
        PathUtils.parent(dir)?.let { ensureDir(source, it) }
        runCatching { source.createDirectory(dir) }
    }
}

/** A configured sync job, persisted by the app. */
@Serializable
data class SyncJob(
    val id: String,
    val name: String,
    val localPath: String,
    val remoteSourceId: String,
    val remotePath: String,
    val mode: SyncMode,
    val deleteExtras: Boolean = false,
    val intervalMinutes: Int = 60,
    val wifiOnly: Boolean = true,
    val enabled: Boolean = true,
    val lastRun: Long = 0,
    val lastResult: String = "",
)

@Suppress("unused")
private fun FileEntry.state() = FileState(size, lastModified, isDirectory)
