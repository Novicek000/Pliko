package app.pliko.core.archive

import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileNames
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.OperationResult
import app.pliko.core.fs.PasswordRequiredException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.Progress
import kotlinx.coroutines.ensureActive
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.tukaani.xz.XZOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Date
import kotlin.coroutines.coroutineContext

object ArchiveTools {

    /**
     * Extracts entries to [targetDir] of [target]. [selection] holds archive paths (files or
     * folders, null = everything); each lands in the target relative to its parent folder.
     */
    suspend fun extract(
        reader: ArchiveReader,
        selection: List<String>?,
        target: FileSource,
        targetDir: String,
        onConflict: suspend (String) -> ConflictChoice,
        onProgress: (Progress) -> Unit = {},
    ): OperationResult {
        val roots = selection?.map { PathUtils.normalize(it) }
        fun rootOf(path: String): String? = when {
            roots == null -> "/"
            else -> roots.firstOrNull { PathUtils.isSameOrDescendant(it, path) }?.let { PathUtils.parent(it) ?: "/" }
        }
        val items = reader.items.filter { rootOf(it.path) != null }
        val totalBytes = if (items.any { it.size < 0 }) 0L else items.sumOf { it.size }
        val totalItems = items.size
        var doneBytes = 0L
        var done = 0
        var skipped = 0
        val failed = mutableListOf<Pair<String, String>>()
        // Decisions are made for top-level names only, like a normal copy.
        val decided = HashMap<String, String?>() // archive top path -> target top path (null = skip)
        val ctx = coroutineContext

        suspend fun targetFor(item: ArchiveItem): String? {
            val base = rootOf(item.path)!!
            val rel = PathUtils.normalize(item.path.removePrefix(if (base == "/") "" else base))
            val top = rel.trim('/').substringBefore('/')
            val topArchivePath = PathUtils.join(base, top)
            if (!decided.containsKey(topArchivePath)) {
                val topTarget = PathUtils.join(targetDir, top)
                val existing = target.stat(topTarget)
                val isDirTop = rel.trim('/').contains('/') || item.isDirectory
                decided[topArchivePath] = if (existing == null) topTarget else {
                    when (onConflict(top)) {
                        ConflictChoice.SKIP -> null
                        ConflictChoice.REPLACE -> { target.delete(topTarget); topTarget }
                        ConflictChoice.KEEP_BOTH -> PathUtils.join(targetDir, FileNames.uniqueName(top, isDirTop) { target.exists(PathUtils.join(targetDir, it)) })
                    }
                }
            }
            val topTarget = decided[topArchivePath] ?: return null
            val rest = rel.trim('/').substringAfter('/', "")
            return if (rest.isEmpty()) topTarget else PathUtils.join(topTarget, rest)
        }

        // Collected first because conflict callbacks suspend and forEach does not.
        val wanted = items.map { it.path }.toHashSet()
        val plan = HashMap<String, String?>()
        for (item in items) plan[item.path] = targetFor(item)
        // Asked once per folder: looking a folder up counts its files, which got slower with every file unpacked into it.
        val ready = HashSet<String>()
        fun dirReady(dir: String) { if (ready.add(dir)) ensureDirs(target, dir) }

        fun progress(name: String) = when {
            // The size is unknown, or proved wrong on the way (gzip counts only up to 4 GB): go by the packed file.
            totalBytes == 0L || doneBytes > totalBytes -> Progress(name, doneBytes, 0L, done, totalItems, reader.readFraction)
            else -> Progress(name, doneBytes, totalBytes, done, totalItems)
        }

        reader.forEach({ it.path in wanted }) { item, input ->
            ctx.ensureActive()
            val dest = plan[item.path]
            if (dest == null) {
                skipped++
                doneBytes += item.size.coerceAtLeast(0)
                return@forEach
            }
            try {
                if (item.isDirectory) {
                    dirReady(dest)
                } else {
                    dirReady(PathUtils.parent(dest) ?: "/")
                    target.openOutput(dest).use { out ->
                        copy(input!!, out) { n ->
                            ctx.ensureActive()
                            doneBytes += n
                            onProgress(progress(item.name))
                        }
                    }
                    if (item.lastModified > 0) runCatching { target.setLastModified(dest, item.lastModified) }
                }
                done++
                onProgress(progress(item.name))
            } catch (e: PasswordRequiredException) {
                runCatching { target.delete(dest) }
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                runCatching { target.delete(dest) }
                throw e
            } catch (e: Exception) {
                runCatching { target.delete(dest) }
                failed += item.name to (e.message ?: e.javaClass.simpleName)
            }
        }
        return OperationResult(done, skipped, failed)
    }

    private fun ensureDirs(source: FileSource, dir: String) {
        val p = PathUtils.normalize(dir)
        val st = source.stat(p)
        if (st != null) return
        PathUtils.parent(p)?.let { ensureDirs(source, it) }
        runCatching { source.createDirectory(p) }
    }

    private fun copy(input: InputStream, out: OutputStream, onBytes: (Long) -> Unit) {
        val buf = ByteArray(128 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            onBytes(n.toLong())
        }
    }

    /** Collects (entry, path inside archive) pairs for items and everything below them. */
    private fun collect(source: FileSource, items: List<FileEntry>): List<Pair<FileEntry, String>> {
        val out = mutableListOf<Pair<FileEntry, String>>()
        fun walk(e: FileEntry, rel: String) {
            out += e to rel
            if (e.isDirectory) source.list(e.path).sortedBy { it.name }.forEach { walk(it, "$rel/${it.name}") }
        }
        items.forEach { walk(it, it.name) }
        return out
    }

    /** The archive just created does not hold what was packed (or cannot be read back). */
    class ArchiveTestException(message: String) : java.io.IOException(message)

    /**
     * Tests a freshly created [archive]: reads every entry back (zip / 7z check their CRCs while
     * doing so) and compares the number and sizes of the files with [items] of [source].
     * Throws [ArchiveTestException] when they differ or the archive cannot be read.
     */
    suspend fun verify(
        archive: File,
        name: String,
        password: String?,
        source: FileSource,
        items: List<FileEntry>,
        onProgress: (Progress) -> Unit = {},
    ) {
        val expected = collect(source, items).filter { !it.first.isDirectory }.map { it.first.size }.sorted()
        val totalBytes = expected.sum()
        val found = mutableListOf<Long>()
        var done = 0L
        val ctx = coroutineContext
        try {
            Archives.open(archive, name, password?.takeIf { it.isNotEmpty() }).use { reader ->
                val buf = ByteArray(128 * 1024)
                reader.forEach({ !it.isDirectory }) { item, input ->
                    var size = 0L
                    if (input != null) while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        done += n
                        onProgress(Progress(item.name, done, totalBytes, found.size, expected.size))
                    }
                    found += size
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ArchiveTestException) {
            throw e
        } catch (e: Exception) {
            throw ArchiveTestException(e.message ?: e.javaClass.simpleName)
        }
        if (found.size != expected.size) throw ArchiveTestException("files: ${found.size} / ${expected.size}")
        if (found.sorted() != expected) throw ArchiveTestException("sizes differ")
    }

    /** How Pliko packs one entry [path] (relative, without a slash at the end) of a zip. */
    internal fun zipParameters(path: String, isDirectory: Boolean, lastModified: Long, encrypt: Boolean) = ZipParameters().apply {
        fileNameInZip = if (isDirectory) "$path/" else path
        compressionMethod = CompressionMethod.DEFLATE
        compressionLevel = CompressionLevel.NORMAL
        lastModifiedFileTime = if (lastModified > 0) lastModified else System.currentTimeMillis()
        if (encrypt && !isDirectory) {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
    }

    /** Creates an archive file [output] from [items] of [source]. */
    suspend fun create(
        format: ArchiveFormat,
        source: FileSource,
        items: List<FileEntry>,
        output: File,
        password: String?,
        onProgress: (Progress) -> Unit = {},
    ) {
        require(format.canCreate) { "Cannot create $format" }
        val all = collect(source, items)
        val totalBytes = all.sumOf { if (it.first.isDirectory) 0L else it.first.size }
        var done = 0L
        val ctx = coroutineContext
        val progress = { name: String, n: Long ->
            ctx.ensureActive()
            done += n
            onProgress(Progress(name, done, totalBytes, 0, all.size))
        }
        val pw = password?.takeIf { it.isNotEmpty() }
        try {
            when (format) {
                ArchiveFormat.ZIP -> ZipOutputStream(BufferedOutputStream(FileOutputStream(output), 256 * 1024), pw?.toCharArray()).use { zip ->
                    for ((e, rel) in all) {
                        val params = zipParameters(rel, e.isDirectory, e.lastModified, pw != null)
                        zip.putNextEntry(params)
                        if (!e.isDirectory) source.openInput(e.path).use { copy(it, zip) { n -> progress(e.name, n) } }
                        zip.closeEntry()
                    }
                }
                ArchiveFormat.SEVEN_Z -> LzmaMemory.use { lzma -> (if (pw != null) SevenZOutputFile(output, pw.toCharArray()) else SevenZOutputFile(output)).use { sz ->
                    sz.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, lzma)))
                    for ((e, rel) in all) {
                        val entry = SevenZArchiveEntry().apply {
                            name = rel
                            isDirectory = e.isDirectory
                            setHasStream(!e.isDirectory)
                            if (e.lastModified > 0) lastModifiedDate = Date(e.lastModified)
                        }
                        sz.putArchiveEntry(entry)
                        if (!e.isDirectory) source.openInput(e.path).use { input ->
                            val buf = ByteArray(128 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                sz.write(buf, 0, n)
                                progress(e.name, n.toLong())
                            }
                        }
                        sz.closeArchiveEntry()
                    }
                } }
                ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ -> {
                    val raw: OutputStream = BufferedOutputStream(FileOutputStream(output), 256 * 1024)
                    fun write(compressed: OutputStream) = TarArchiveOutputStream(compressed, "UTF-8").use { tar ->
                        tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                        tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                        for ((e, rel) in all) {
                            val entry = TarArchiveEntry(if (e.isDirectory) "$rel/" else rel)
                            if (!e.isDirectory) entry.size = e.size
                            if (e.lastModified > 0) entry.setModTime(e.lastModified)
                            tar.putArchiveEntry(entry)
                            if (!e.isDirectory) source.openInput(e.path).use { copy(it, tar) { n -> progress(e.name, n) } }
                            tar.closeArchiveEntry()
                        }
                    }
                    when (format) {
                        ArchiveFormat.TAR_GZ -> write(GzipCompressorOutputStream(raw))
                        ArchiveFormat.TAR_XZ -> LzmaMemory.use { write(XZOutputStream(raw, it)) }
                        else -> write(raw)
                    }
                }
                ArchiveFormat.ISO -> {
                    val writer = IsoWriter(output.name.substringBeforeLast('.'))
                    for ((e, rel) in all) {
                        writer.add(rel, e.isDirectory, e.size, e.lastModified, if (e.isDirectory) null else ({ source.openInput(e.path) }))
                    }
                    writer.write(output) { n -> progress(output.name, n) }
                }
                else -> error("unsupported")
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }
}
