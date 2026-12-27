package app.pliko.core.archive

import app.pliko.core.fs.PasswordRequiredException
import app.pliko.core.fs.PathUtils
import java.io.Closeable
import java.io.File
import java.io.InputStream

/** [canEdit]: files inside can be added, changed, renamed and deleted (see [ArchiveEdit]). */
enum class ArchiveFormat(val extension: String, val canCreate: Boolean = false, val canEncrypt: Boolean = false, val canEdit: Boolean = false) {
    ZIP("zip", canCreate = true, canEncrypt = true, canEdit = true),
    SEVEN_Z("7z", canCreate = true, canEncrypt = true, canEdit = true),
    RAR("rar"),
    TAR("tar", canCreate = true, canEdit = true),
    TAR_GZ("tar.gz", canCreate = true, canEdit = true),
    TAR_BZ2("tar.bz2", canEdit = true),
    TAR_XZ("tar.xz", canCreate = true, canEdit = true),
    GZ("gz"),
    BZ2("bz2"),
    XZ("xz"),
    LZMA("lzma"),
    ISO("iso", canCreate = true),
    CPIO("cpio"),
    AR("ar"),
    ARJ("arj"),
}

/** One entry in an archive. [path] is absolute inside the archive ("/dir/file.txt"). */
data class ArchiveItem(
    val path: String,
    val isDirectory: Boolean,
    /** Unpacked size in bytes, or -1 when the format does not store it (bz2, some gz). */
    val size: Long,
    val lastModified: Long,
    val encrypted: Boolean = false,
    /** Reader specific handle (header object, index...). */
    internal val handle: Any? = null,
) {
    val name: String get() = PathUtils.name(path)
}

interface ArchiveReader : Closeable {
    val format: ArchiveFormat

    /** All entries. Throws [PasswordRequiredException] when even the listing is encrypted. */
    val items: List<ArchiveItem>

    /** Opens one entry. Throws [PasswordRequiredException] for a missing / wrong password. */
    fun open(item: ArchiveItem): InputStream

    /** How much of the packed file has been read so far (0..1); null when the reader does not track it. */
    val readFraction: Float? get() = null

    /**
     * Visits the entries accepted by [filter] in archive order with their data. Streaming formats
     * (tar.gz...) override this to read the archive only once.
     */
    fun forEach(filter: (ArchiveItem) -> Boolean, visit: (ArchiveItem, InputStream?) -> Unit) {
        for (item in items) {
            if (!filter(item)) continue
            if (item.isDirectory) visit(item, null) else open(item).use { visit(item, it) }
        }
    }
}

object Archives {
    private val multiExtensions = listOf(
        "tar.gz" to ArchiveFormat.TAR_GZ, "tgz" to ArchiveFormat.TAR_GZ, "taz" to ArchiveFormat.TAR_GZ,
        "tar.bz2" to ArchiveFormat.TAR_BZ2, "tbz2" to ArchiveFormat.TAR_BZ2, "tbz" to ArchiveFormat.TAR_BZ2,
        "tar.xz" to ArchiveFormat.TAR_XZ, "txz" to ArchiveFormat.TAR_XZ,
    )
    private val single = mapOf(
        "zip" to ArchiveFormat.ZIP, "jar" to ArchiveFormat.ZIP, "apk" to ArchiveFormat.ZIP, "xapk" to ArchiveFormat.ZIP,
        "apks" to ArchiveFormat.ZIP, "epub" to ArchiveFormat.ZIP, "cbz" to ArchiveFormat.ZIP,
        "7z" to ArchiveFormat.SEVEN_Z, "cb7" to ArchiveFormat.SEVEN_Z,
        "rar" to ArchiveFormat.RAR, "cbr" to ArchiveFormat.RAR,
        "tar" to ArchiveFormat.TAR, "gz" to ArchiveFormat.GZ, "bz2" to ArchiveFormat.BZ2, "xz" to ArchiveFormat.XZ,
        "lzma" to ArchiveFormat.LZMA, "iso" to ArchiveFormat.ISO, "cpio" to ArchiveFormat.CPIO,
        "ar" to ArchiveFormat.AR, "deb" to ArchiveFormat.AR, "arj" to ArchiveFormat.ARJ,
    )

    fun formatForName(name: String): ArchiveFormat? {
        val lower = name.lowercase()
        multiExtensions.firstOrNull { lower.endsWith("." + it.first) }?.let { return it.second }
        return single[lower.substringAfterLast('.', "")]
    }

    fun isArchive(name: String): Boolean = formatForName(name) != null

    /** Sniffs magic bytes, falling back to the file name. */
    fun detect(file: File, name: String = file.name): ArchiveFormat? {
        val head = ByteArray(8)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        fun starts(vararg b: Int) = n >= b.size && b.indices.all { head[it] == b[it].toByte() }
        val byName = formatForName(name)
        return when {
            starts(0x50, 0x4B) -> ArchiveFormat.ZIP
            starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> ArchiveFormat.SEVEN_Z
            starts(0x52, 0x61, 0x72, 0x21) -> ArchiveFormat.RAR
            starts(0x1F, 0x8B) -> if (byName == ArchiveFormat.GZ) ArchiveFormat.GZ else if (byName == ArchiveFormat.TAR_GZ) ArchiveFormat.TAR_GZ else byName ?: ArchiveFormat.GZ
            starts(0x42, 0x5A, 0x68) -> if (byName == ArchiveFormat.TAR_BZ2) ArchiveFormat.TAR_BZ2 else ArchiveFormat.BZ2.takeIf { byName != ArchiveFormat.TAR_BZ2 }
            starts(0xFD, 0x37, 0x7A, 0x58, 0x5A) -> if (byName == ArchiveFormat.TAR_XZ) ArchiveFormat.TAR_XZ else ArchiveFormat.XZ
            else -> byName
        }
    }

    /**
     * Opens [file] as an archive. [password] may be null; readers throw
     * [PasswordRequiredException] when one is needed.
     */
    fun open(file: File, name: String = file.name, password: String? = null): ArchiveReader {
        val format = detect(file, name) ?: throw java.io.IOException("Unsupported archive: $name")
        return when (format) {
            ArchiveFormat.ZIP -> ZipReader(file, password)
            ArchiveFormat.SEVEN_Z -> SevenZReader(file, password)
            ArchiveFormat.RAR -> RarReader(file, password)
            ArchiveFormat.ISO -> IsoReader(file)
            ArchiveFormat.GZ, ArchiveFormat.BZ2, ArchiveFormat.XZ, ArchiveFormat.LZMA -> {
                // A ".gz" may still be a tarball ("backup.gz"); peek inside.
                if (StreamingReader.containsTar(file, format)) StreamingReader(file, tarOf(format)) else SingleFileReader(file, name, format)
            }
            else -> StreamingReader(file, format)
        }
    }

    private fun tarOf(f: ArchiveFormat) = when (f) {
        ArchiveFormat.GZ -> ArchiveFormat.TAR_GZ
        ArchiveFormat.BZ2 -> ArchiveFormat.TAR_BZ2
        ArchiveFormat.XZ -> ArchiveFormat.TAR_XZ
        else -> ArchiveFormat.TAR
    }

    internal fun cleanPath(raw: String): String = PathUtils.normalize(raw.replace('\\', '/'))
}
