package app.pliko.core.fs

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** What a recursive chmod changes inside folders (as in FileZilla). */
enum class PermissionTarget { ALL, FILES_ONLY, FOLDERS_ONLY }

/** "chmod" for sources that support it, optionally into folders. */
object Permissions {
    /** "rwxr-xr-x" for 0755. */
    fun symbolic(mode: Int): String = buildString {
        for (shift in intArrayOf(6, 3, 0)) {
            val b = (mode shr shift) and 7
            append(if (b and 4 != 0) 'r' else '-')
            append(if (b and 2 != 0) 'w' else '-')
            append(if (b and 1 != 0) 'x' else '-')
        }
    }

    /** "755" for 0755. */
    fun octal(mode: Int): String = Integer.toOctalString(mode and 0x1FF).padStart(3, '0')

    /** Parses "755" / "0755"; null when it is not 3 octal digits. */
    fun parse(text: String): Int? = text.trim().removePrefix("0").takeIf { it.length == 3 && it.all { c -> c in '0'..'7' } }?.toInt(8)

    /**
     * Applies [mode] to [items]. With [recursive], everything inside chosen folders too, limited
     * by [target]. The chosen items themselves always get [mode] (unless excluded by [target]
     * when [recursive]). Returns failures as (name, message).
     */
    suspend fun apply(
        source: FileSource,
        items: List<FileEntry>,
        mode: Int,
        recursive: Boolean,
        target: PermissionTarget = PermissionTarget.ALL,
        onProgress: (name: String, done: Int) -> Unit = { _, _ -> },
    ): List<Pair<String, String>> {
        val failed = mutableListOf<Pair<String, String>>()
        var done = 0
        val ctx = coroutineContext
        fun wanted(e: FileEntry) = !recursive || when (target) {
            PermissionTarget.ALL -> true
            PermissionTarget.FILES_ONLY -> !e.isDirectory
            PermissionTarget.FOLDERS_ONLY -> e.isDirectory
        }
        fun visit(e: FileEntry) {
            ctx.ensureActive()
            if (wanted(e)) {
                try {
                    source.setPermissions(e.path, mode)
                } catch (ex: Exception) {
                    failed += e.name to (ex.message ?: ex.javaClass.simpleName)
                }
            }
            done++
            onProgress(e.name, done)
            if (recursive && e.isDirectory) {
                val children = try { source.list(e.path) } catch (ex: Exception) { failed += e.name to (ex.message ?: ""); emptyList() }
                children.forEach { visit(it) }
            }
        }
        items.forEach { visit(it) }
        return failed
    }
}
