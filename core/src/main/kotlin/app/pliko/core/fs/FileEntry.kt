package app.pliko.core.fs

/**
 * A single entry (file or folder) of any [FileSource].
 *
 * [path] is the absolute path inside its source, always using '/' as separator.
 */
data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    /** Number of children for directories, or -1 when unknown. */
    val childCount: Int = -1,
    val isHidden: Boolean = name.startsWith("."),
) {
    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()

    val parentPath: String?
        get() = PathUtils.parent(path)
}
