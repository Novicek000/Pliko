package app.pliko.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.webkit.MimeTypeMap
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/**
 * USB drives on phones that keep them hidden from apps.
 *
 * On AOSP-based Android (Pixel and others) a USB flash drive is mounted as an "invisible" public
 * volume: it is missing from StorageManager.getStorageVolumes() and has no /storage/XXXX-XXXX path,
 * even with "All files access". Only the system documents provider can read it. Pliko therefore
 * notices the plugged-in drive through UsbManager, asks the user once to pick it in the system
 * folder picker, and then browses it through [SafFileSource].
 */
object UsbDrives {
    const val AUTHORITY = "com.android.externalstorage.documents"
    const val PREFIX = "usb:"

    /** Tests: volumes treated as hidden from apps (like USB drives on a Pixel), by uuid. */
    @Volatile var debugHiddenUuids: Set<String> = emptySet()
    /** Tests: where the system folder picker opens (a real hidden drive can't be named in advance). */
    @Volatile var debugInitialUri: Uri? = null
    /** Tests: pretend this many USB drives are plugged in. */
    @Volatile var debugPlugged: Int? = null

    /** Tests: volumes treated as USB drives, by uuid. */
    @Volatile var debugUsbUuids: Set<String> = emptySet()

    /**
     * True when the volume [uuid] is a USB drive and not a memory card. The name shown to the user does not tell:
     * a drive labelled "KINGSTON" is called just that. Asks Android's own list of disks, then the mounted devices
     * (USB drives are SCSI disks, major number 8; cards are not).
     */
    fun isUsbVolume(context: Context, uuid: String?): Boolean {
        if (uuid == null) return false
        if (uuid in debugUsbUuids) return true
        return diskIsUsb(context, uuid) ?: runCatching {
            java.io.File("/proc/self/mountinfo").useLines { lines -> lines.any { it.contains("/$uuid ") && it.contains("/public:8,") } }
        }.getOrDefault(false)
    }

    @android.annotation.SuppressLint("DiscouragedPrivateApi", "PrivateApi")
    private fun diskIsUsb(context: Context, uuid: String): Boolean? = runCatching {
        val sm = context.getSystemService(android.os.storage.StorageManager::class.java)
        val volumes = sm.javaClass.getMethod("getVolumes").invoke(sm) as List<*>
        val volume = volumes.first { it != null && it.javaClass.getMethod("getFsUuid").invoke(it) == uuid }!!
        val disk = volume.javaClass.getMethod("getDisk").invoke(volume)!!
        disk.javaClass.getMethod("isUsb").invoke(disk) as Boolean
    }.getOrNull()

    /** Hidden drives (uuid) ejected in Pliko and still plugged in; cleared when a drive is pulled out. */
    val ejected: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Volumes (uuid) being ejected or formatted right now: nothing in Pliko may touch them (see [VolumeJobs]). */
    val ejecting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val calls = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    /** Runs a call to the documents provider for drive [uuid]; refused while the drive is being ejected. */
    fun <T> call(uuid: String, block: () -> T): T {
        val running = calls.getOrPut(uuid) { java.util.concurrent.atomic.AtomicInteger() }
        running.incrementAndGet()
        try {
            if (uuid in ejecting) throw FileSourceException("The drive is being ejected")
            return block()
        } finally {
            running.decrementAndGet()
        }
    }

    /** True while the documents provider is being asked about drive [uuid]. */
    fun callsRunning(uuid: String): Boolean = (calls[uuid]?.get() ?: 0) > 0

    /** Number of plugged-in USB mass storage devices (pendrives, card readers, disks). */
    fun massStorageCount(context: Context): Int = debugPlugged ?: runCatching {
        val usb = context.getSystemService(UsbManager::class.java) ?: return 0
        usb.deviceList.values.count { d ->
            d.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE ||
                (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
        }
    }.getOrDefault(0)

    /** Volume uuid of a tree from the external storage provider ("1234-ABCD:" → "1234-ABCD"), null for internal storage. */
    fun uuidOf(tree: Uri): String? {
        if (tree.authority != AUTHORITY) return null
        val doc = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        val uuid = doc.substringBefore(':', "")
        return uuid.takeIf { it.isNotEmpty() && it != "primary" && it != "home" }
    }

    /** Trees on removable volumes that the user has already granted, best (volume root) first. */
    fun grantedTrees(context: Context): Map<String, Uri> {
        val trees = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission }
            .map { it.uri }
            .filter { uuidOf(it) != null }
            .sortedBy { DocumentsContract.getTreeDocumentId(it).length }
        val result = LinkedHashMap<String, Uri>()
        for (t in trees) result.getOrPut(uuidOf(t)!!) { t }
        return result
    }

    /** Keeps access to a tree the user picked. Returns its uuid, or null when it isn't a removable drive. */
    fun accept(context: Context, tree: Uri): String? {
        val uuid = uuidOf(tree) ?: return null
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure { return null }
        return uuid
    }

    fun sourceId(uuid: String) = PREFIX + uuid
}

/** Browses a drive (or a folder of it) granted through the system folder picker. Paths start at "/" = the granted folder. */
class SafFileSource(private val context: Context, val uuid: String, private val tree: Uri) : FileSource {
    override val id: String = UsbDrives.sourceId(uuid)
    private val resolver: ContentResolver get() = context.contentResolver
    private val baseDoc: String = DocumentsContract.getTreeDocumentId(tree)

    /** Every use of the system's documents provider goes through here. */
    private fun <T> io(block: () -> T): T = UsbDrives.call(uuid, block)

    private fun docId(path: String): String {
        val rel = PathUtils.normalize(path).removePrefix("/")
        if (rel.isEmpty()) return baseDoc
        return if (baseDoc.endsWith(":")) baseDoc + rel else "$baseDoc/$rel"
    }

    private fun uri(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId(path))

    private val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
    )

    private fun entry(c: Cursor, path: String): FileEntry {
        val name = c.getString(1) ?: PathUtils.name(path)
        val dir = c.getString(2) == Document.MIME_TYPE_DIR
        return FileEntry(
            name = if (path == "/") name else PathUtils.name(path),
            path = path,
            isDirectory = dir,
            size = if (dir || c.isNull(3)) 0 else c.getLong(3),
            lastModified = if (c.isNull(4)) 0 else c.getLong(4),
        )
    }

    /** Label of the drive as the system shows it (e.g. "SanDisk USB drive"). */
    fun rootName(): String? = runCatching {
        io { resolver.query(uri("/"), columns, null, null, null)?.use { if (it.moveToFirst()) it.getString(1) else null } }
    }.getOrNull()

    /** True while the drive is plugged in and readable. */
    fun available(): Boolean = runCatching {
        io { resolver.query(uri("/"), columns, null, null, null)?.use { it.moveToFirst() } == true }
    }.getOrDefault(false)

    override fun list(path: String): List<FileEntry> = io { read(path) }

    private fun read(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId(p))
        val cursor = try {
            resolver.query(children, columns, null, null, null)
        } catch (e: Exception) {
            throw FileSourceException(e.message ?: "list failed", e)
        } ?: throw FileSourceException("Cannot read $p")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    add(entry(c, PathUtils.join(p, name)))
                }
            }
        }
    }

    override fun stat(path: String): FileEntry? = runCatching {
        val p = PathUtils.normalize(path)
        io { resolver.query(uri(p), columns, null, null, null)?.use { c -> if (c.moveToFirst()) entry(c, p) else null } }
    }.getOrNull()

    override fun openInput(path: String): InputStream =
        io { resolver.openInputStream(uri(path)) } ?: throw FileNotFoundException(path)

    override fun openInput(path: String, offset: Long): InputStream {
        if (offset <= 0) return openInput(path)
        val pfd = io { resolver.openFileDescriptor(uri(path), "r") } ?: throw FileNotFoundException(path)
        val input = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        runCatching { input.channel.position(offset) }.onFailure { app.pliko.core.fs.StreamUtils.skipFully(input, offset) }
        return input
    }

    override fun openOutput(path: String): OutputStream {
        val p = PathUtils.normalize(path)
        if (stat(p) == null) createFile(p)
        return io { resolver.openOutputStream(uri(p), "wt") } ?: throw FileNotFoundException(p)
    }

    private fun create(path: String, mime: String): FileEntry {
        val p = PathUtils.normalize(path)
        val parent = PathUtils.parent(p) ?: throw FileSourceException("Cannot create /")
        val name = PathUtils.name(p)
        val created = io { DocumentsContract.createDocument(resolver, uri(parent), mime, name) }
            ?: throw FileSourceException("Cannot create $name")
        val doc = DocumentsContract.getDocumentId(created)
        // The provider may pick another name ("a (1).txt") when the name is taken.
        val realName = doc.substringAfter(':').substringAfterLast('/').ifEmpty { name }
        val realPath = PathUtils.join(parent, realName)
        return stat(realPath) ?: stat(p) ?: throw FileSourceException("Cannot create $name")
    }

    override fun createDirectory(path: String): FileEntry = create(path, Document.MIME_TYPE_DIR)

    override fun createFile(path: String): FileEntry {
        val ext = PathUtils.name(path).substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        return create(path, mime)
    }

    override fun delete(path: String) {
        if (!io { DocumentsContract.deleteDocument(resolver, uri(path)) }) throw FileSourceException("Cannot delete $path")
    }

    override fun rename(path: String, newName: String): FileEntry {
        val p = PathUtils.normalize(path)
        io { DocumentsContract.renameDocument(resolver, uri(p), newName) } ?: throw FileSourceException("Cannot rename $p")
        val target = PathUtils.join(PathUtils.parent(p) ?: "/", newName)
        return stat(target) ?: throw FileSourceException("Cannot rename $p")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        val f = PathUtils.normalize(from)
        val parent = PathUtils.parent(f) ?: return false
        if (stat(PathUtils.join(toDirectory, newName)) != null) return false
        val moved = io { DocumentsContract.moveDocument(resolver, uri(f), uri(parent), uri(toDirectory)) } ?: return false
        val oldName = PathUtils.name(f)
        if (oldName != newName) io { DocumentsContract.renameDocument(resolver, moved, newName) } ?: return false
        true
    }.getOrDefault(false)

    /**
     * Total and free bytes of the drive, read from any file on it; null when unknown.
     * With [probe] an empty drive is measured through a tiny temporary file.
     */
    fun space(probe: Boolean): Pair<Long, Long>? {
        var dirs = listOf("/")
        var looked = 0
        repeat(3) {
            val next = mutableListOf<String>()
            for (d in dirs) {
                val items = runCatching { list(d) }.getOrNull() ?: continue
                for (e in items) {
                    if (++looked > 200) return null
                    if (e.isDirectory) { next += e.path; continue }
                    val r = runCatching {
                        io {
                            resolver.openFileDescriptor(uri(e.path), "r")?.use { pfd ->
                                val st = Os.fstatvfs(pfd.fileDescriptor)
                                st.f_blocks * st.f_frsize to st.f_bavail * st.f_frsize
                            }
                        }
                    }.getOrNull()
                    if (r != null && r.first > 0) return r
                }
            }
            dirs = next
        }
        if (!probe) return null
        // Empty drive: create a temporary file to measure it.
        return runCatching {
            val probe = "/.pliko-space"
            createFile(probe)
            try {
                io {
                    resolver.openFileDescriptor(uri(probe), "r")?.use { pfd ->
                        val st = Os.fstatvfs(pfd.fileDescriptor)
                        st.f_blocks * st.f_frsize to st.f_bavail * st.f_frsize
                    }
                }
            } finally {
                runCatching { delete(probe) }
            }
        }.getOrNull()
    }
}
