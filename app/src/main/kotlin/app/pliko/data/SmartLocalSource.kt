package app.pliko.data

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.LocalFileSource
import app.pliko.core.fs.PathUtils
import app.pliko.shizuku.ShizukuFileSource
import java.io.InputStream
import java.io.OutputStream

/**
 * The normal "local" source. Paths inside Android/data and Android/obb (blocked for apps since
 * Android 11) are routed through root when root is enabled and granted, otherwise through
 * Shizuku when the user turned that on.
 */
class SmartLocalSource(
    private val local: LocalFileSource,
    private val shizuku: ShizukuFileSource,
    private val useShizuku: () -> Boolean,
    private val shizukuReady: () -> Boolean,
    private val rootStorage: FileSource? = null,
    private val useRoot: () -> Boolean = { false },
    /** Like [useRoot] but never blocks (for the UI thread). */
    private val rootKnownReady: () -> Boolean = { false },
) : FileSource {
    override val id: String = "local"

    fun isRestricted(path: String): Boolean {
        val segments = PathUtils.normalize(path).trim('/').split('/')
        val idx = segments.indexOf("Android")
        if (idx < 0 || idx + 1 >= segments.size) return false
        val next = segments[idx + 1]
        // .../Android/data or .../Android/obb on a storage volume ("storage/emulated/0/Android/data").
        return (next == "data" || next == "obb") && segments.firstOrNull() in setOf("storage", "sdcard", "mnt")
    }

    private fun pick(path: String): FileSource = when {
        !isRestricted(path) -> local
        rootStorage != null && useRoot() -> rootStorage
        useShizuku() && shizukuReady() -> shizuku
        else -> local
    }

    override fun list(path: String): List<FileEntry> {
        val p = app.pliko.core.fs.PathUtils.normalize(path)
        if (p != "/") return pick(path).list(path)
        // Apps may not list "/" itself, but most top-level folders are still reachable.
        val real = runCatching { pick(path).list(path) }.getOrDefault(emptyList())
        if (real.isNotEmpty()) return real
        return ROOT_DIRS.mapNotNull { name -> runCatching { pick("/$name").stat("/$name") }.getOrNull() }
    }
    override fun stat(path: String): FileEntry? = pick(path).stat(path)
    override fun openInput(path: String): InputStream = pick(path).openInput(path)
    override fun openInput(path: String, offset: Long): InputStream = pick(path).openInput(path, offset)
    override fun openOutput(path: String): OutputStream = pick(path).openOutput(path)
    override fun createDirectory(path: String): FileEntry = pick(path).createDirectory(path)
    override fun createFile(path: String): FileEntry = pick(path).createFile(path)
    override fun delete(path: String) = pick(path).delete(path)
    override fun rename(path: String, newName: String): FileEntry = pick(path).rename(path, newName)
    override fun setLastModified(path: String, time: Long): Boolean = pick(path).setLastModified(path, time)

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val a = pick(from)
        val b = pick(toDirectory)
        return if (a === b) a.moveWithin(from, toDirectory, newName) else false
    }

    /** True when [path] needs Shizuku but it is not usable (UI shows a hint). */
    fun needsShizuku(path: String): Boolean = isRestricted(path) && !(useShizuku() && shizukuReady()) && !(rootStorage != null && rootKnownReady())

    private companion object {
        val ROOT_DIRS = listOf(
            "apex", "cache", "config", "data", "dev", "etc", "mnt", "odm", "oem", "proc", "product",
            "sdcard", "storage", "sys", "system", "system_ext", "vendor",
        )
    }
}
