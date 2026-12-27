package app.pliko.core.archive

import app.pliko.core.fs.PasswordRequiredException
import app.pliko.core.fs.Progress
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Date
import java.util.IdentityHashMap

/** A file or folder put into an archive. */
internal class ArchiveAddition(
    /** Absolute path inside the archive. */
    val path: String,
    val isDirectory: Boolean,
    /** -1 when unknown. */
    val size: Long,
    val lastModified: Long,
    /** Index of the entry whose contents this replaces; its permissions and encryption are kept. */
    val replaces: Int?,
    val open: () -> InputStream,
)

/** What to change. Entries are named by their index in [ArchiveReader.items]; everything else stays. */
internal class ArchivePlan(val removed: Set<Int>, val renamed: Map<Int, String>, val added: List<ArchiveAddition>)

/** Writes a changed copy of an archive; the original is only read. */
internal object ArchiveEditor {

    /**
     * Writes [source] changed by [plan] to [target]. Throws [PasswordRequiredException] when the change
     * cannot be made without the archive's password. [onProgress] may throw to stop.
     */
    fun rewrite(source: File, reader: ArchiveReader, password: String?, plan: ArchivePlan, target: File, onProgress: (Progress) -> Unit) {
        when (reader.format) {
            ArchiveFormat.ZIP -> zip(source, reader, password, plan, target, onProgress)
            ArchiveFormat.SEVEN_Z -> LzmaMemory.use { sevenZ(source, reader, password, plan, target, it, onProgress) }
            ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2 -> tar(source, reader, plan, target, null, onProgress)
            ArchiveFormat.TAR_XZ -> LzmaMemory.use { tar(source, reader, plan, target, it, onProgress) }
            else -> throw IOException("${reader.format.extension.uppercase()}: read-only format")
        }
        // Read the list back: better to stop here than to replace a good archive with a broken one.
        if (reader.format == ArchiveFormat.ZIP || reader.format == ArchiveFormat.SEVEN_Z) {
            val expected = reader.items.size - plan.removed.size + plan.added.size
            val found = (if (reader.format == ArchiveFormat.ZIP) ZipReader(target, password) else SevenZReader(target, password)).use { it.items.size }
            if (found != expected) throw IOException("Archive check failed: $found / $expected")
        }
    }

    private class Counter(private val total: Long, private val items: Int, private val report: (Progress) -> Unit) {
        private var done = 0L
        var name = ""
        fun add(n: Long) {
            done += n
            report(Progress(name, done, total, 0, items))
        }
    }

    private fun copy(input: InputStream, onBytes: (Long) -> Unit, write: (ByteArray, Int) -> Unit) {
        val buf = ByteArray(128 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            write(buf, n)
            onBytes(n.toLong())
        }
    }

    /** Creates [target] and makes sure it is really on the disk before it replaces the original. */
    private fun writing(target: File, block: (OutputStream) -> Unit) {
        FileOutputStream(target).use { file ->
            val out = BufferedOutputStream(file, 256 * 1024)
            block(out)
            out.flush()
            runCatching { file.fd.sync() }
        }
    }

    // ------------------------------------------------------------------ zip

    /** Counts what goes through, and at the end keeps zip4j's own list of entries instead of writing it. */
    private class EntriesOnly(private val out: OutputStream) : OutputStream() {
        var written = 0L
            private set
        var tail: ByteArrayOutputStream? = null
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            tail?.let { it.write(b, off, len); return }
            out.write(b, off, len)
            written += len
        }
        override fun close() {}
    }

    private fun zip(source: File, reader: ArchiveReader, password: String?, plan: ArchivePlan, target: File, onProgress: (Progress) -> Unit) {
        val items = reader.items
        val protected = items.filter { it.encrypted && !it.isDirectory }
        fun encrypts(a: ArchiveAddition) = !a.isDirectory && (a.replaces?.let { items[it].encrypted } ?: protected.isNotEmpty())
        if (plan.added.any(::encrypts)) {
            if (password.isNullOrEmpty()) throw PasswordRequiredException(false)
            // A new file under a mistyped password could not be opened with the rest.
            protected.filter { it.size > 0 }.minByOrNull { it.size }?.let { item ->
                reader.open(item).use { input -> copy(input, {}) { _, _ -> } }
            }
        }
        RandomAccessFile(source, "r").use { raf ->
            val bytes = ZipFileBytes(raf)
            val dir = ZipDirectory.read(bytes)
            if (dir.records.size != items.size) throw IOException("ZIP: damaged file")
            val starts = dir.records.map { it.offset }.distinct().sorted()
            fun endOf(start: Long): Long = starts.binarySearch(start).let { starts.getOrNull(it + 1) ?: dir.dataEnd }
            val kept = dir.records.withIndex().filter { it.index !in plan.removed }.sortedBy { it.value.offset }
            val total = kept.sumOf { endOf(it.value.offset) - it.value.offset } + plan.added.sumOf { it.size.coerceAtLeast(0) }
            val counter = Counter(total, kept.size + plan.added.size, onProgress)
            val old = plan.added.mapNotNull { a -> a.replaces?.let { a.path to dir.records[it] } }.toMap()

            writing(target) { out ->
                var position = 0L
                fun range(from: Long, to: Long) {
                    val buf = ByteArray(256 * 1024)
                    raf.seek(from)
                    var left = to - from
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                        if (n < 0) throw IOException("ZIP: damaged file")
                        out.write(buf, 0, n)
                        left -= n
                        position += n
                        counter.add(n.toLong())
                    }
                }
                // What stands before the first entry (a self-extracting program) stays there.
                range(0, starts.firstOrNull() ?: dir.dataEnd)
                for ((index, record) in kept) {
                    counter.name = items[index].name
                    val start = record.offset
                    val end = endOf(start)
                    val fixed = bytes.read(start, 30)
                    fun short(at: Int) = (fixed[at].toInt() and 0xFF) or ((fixed[at + 1].toInt() and 0xFF) shl 8)
                    if (short(0) != (ZipDirectory.LOCAL and 0xFFFF) || short(2) != (ZipDirectory.LOCAL ushr 16)) throw IOException("ZIP: damaged entry ${items[index].name}")
                    val nameLength = short(26)
                    record.offset = position
                    plan.renamed[index]?.let { path -> record.rename(path.trimStart('/') + if (items[index].isDirectory) "/" else "") }
                    if (index in plan.renamed) {
                        val header = record.localHeader(fixed)
                        out.write(header)
                        position += header.size
                        range(start + 30 + nameLength, end)
                    } else {
                        range(start, end)
                    }
                }

                val records = kept.sortedBy { it.index }.map { it.value }.toMutableList()
                if (plan.added.isNotEmpty()) {
                    val base = position
                    val sink = EntriesOnly(out)
                    val zip = ZipOutputStream(sink, password?.takeIf { it.isNotEmpty() }?.toCharArray())
                    for (a in plan.added) {
                        counter.name = a.path.substringAfterLast('/')
                        zip.putNextEntry(ArchiveTools.zipParameters(a.path.trimStart('/'), a.isDirectory, a.lastModified, encrypts(a)))
                        if (!a.isDirectory) a.open().use { input -> copy(input, counter::add) { b, n -> zip.write(b, 0, n) } }
                        zip.closeEntry()
                    }
                    val list = ByteArrayOutputStream()
                    sink.tail = list
                    zip.close()
                    position += sink.written
                    val new = ZipDirectory.read(ZipTailBytes(sink.written, list.toByteArray()), sink.written).records
                    if (new.size != plan.added.size) throw IOException("ZIP: internal error")
                    new.forEachIndexed { i, r ->
                        r.offset += base
                        old[plan.added[i].path]?.let(r::attributesFrom)
                    }
                    records += new
                }
                ZipDirectory(records, dir.comment, position).write(out, position)
            }
        }
    }

    // ------------------------------------------------------------------ 7z

    /** 7z packs files together, so all of them are unpacked and packed again. */
    private fun sevenZ(source: File, reader: ArchiveReader, password: String?, plan: ArchivePlan, target: File, lzma: LZMA2Options, onProgress: (Progress) -> Unit) {
        val items = reader.items
        val pw = password?.takeIf { it.isNotEmpty() }
        val namesHidden = pw != null && runCatching { SevenZReader(source, null).close() }.exceptionOrNull() is PasswordRequiredException
        val counter = Counter(
            items.filterIndexed { i, _ -> i !in plan.removed }.sumOf { it.size.coerceAtLeast(0) } + plan.added.sumOf { it.size.coerceAtLeast(0) },
            items.size - plan.removed.size + plan.added.size, onProgress,
        )
        val indexOf = IdentityHashMap<ArchiveItem, Int>().apply { items.forEachIndexed { i, item -> put(item, i) } }
        (if (pw != null) SevenZOutputFile(target, pw.toCharArray()) else SevenZOutputFile(target)).use { out ->
            out.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, lzma)))
            var written = 0
            reader.forEach({ indexOf[it] !in plan.removed }) { item, input ->
                val index = indexOf[item]!!
                val old = item.handle as SevenZArchiveEntry
                counter.name = item.name
                out.putArchiveEntry(SevenZArchiveEntry().apply {
                    name = plan.renamed[index]?.trimStart('/') ?: old.name ?: item.path.trimStart('/')
                    isDirectory = item.isDirectory
                    setHasStream(!item.isDirectory && old.size > 0)
                    if (old.hasLastModifiedDate) lastModifiedDate = old.lastModifiedDate
                    if (old.hasCreationDate) creationDate = old.creationDate
                    if (old.hasAccessDate) accessDate = old.accessDate
                    if (old.hasWindowsAttributes) windowsAttributes = old.windowsAttributes
                })
                if (input != null) copy(input, counter::add) { b, n -> out.write(b, 0, n) }
                out.closeArchiveEntry()
                written++
            }
            if (written != items.size - plan.removed.size) throw IOException("7Z: damaged file")
            for (a in plan.added) {
                counter.name = a.path.substringAfterLast('/')
                val old = a.replaces?.let { items[it].handle as SevenZArchiveEntry }
                out.putArchiveEntry(SevenZArchiveEntry().apply {
                    name = a.path.trimStart('/')
                    isDirectory = a.isDirectory
                    setHasStream(!a.isDirectory)
                    if (a.lastModified > 0) lastModifiedDate = Date(a.lastModified)
                    if (old != null && old.hasWindowsAttributes) windowsAttributes = old.windowsAttributes
                })
                if (!a.isDirectory) a.open().use { input -> copy(input, counter::add) { b, n -> out.write(b, 0, n) } }
                out.closeArchiveEntry()
            }
        }
        if (namesHidden) SevenZHeaderCrypt.encryptNames(target, pw!!)
        runCatching { RandomAccessFile(target, "rw").use { it.fd.sync() } }
    }

    // ------------------------------------------------------------------ tar

    private fun tar(source: File, reader: ArchiveReader, plan: ArchivePlan, target: File, lzma: LZMA2Options?, onProgress: (Progress) -> Unit) {
        val items = reader.items
        val counter = Counter(
            items.filterIndexed { i, _ -> i !in plan.removed }.sumOf { it.size.coerceAtLeast(0) } + plan.added.sumOf { it.size.coerceAtLeast(0) },
            items.size - plan.removed.size + plan.added.size, onProgress,
        )
        // Hard links name the file they belong to, so they have to follow its new name.
        val movedTo = plan.renamed.entries.associate { (i, path) -> items[i].path to path.trimStart('/') }
        writing(target) { raw ->
            val packed = when (reader.format) {
                ArchiveFormat.TAR_GZ -> GzipCompressorOutputStream(raw)
                ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(raw)
                ArchiveFormat.TAR_XZ -> XZOutputStream(raw, lzma ?: LZMA2Options())
                else -> raw
            }
            val tar = TarArchiveOutputStream(packed, "UTF-8")
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            tar.setAddPaxHeadersForNonAsciiNames(true)
            val replaced = HashMap<Int, TarArchiveEntry>()
            val wanted = plan.added.mapNotNull { it.replaces }.toSet()
            StreamingReader(source, reader.format).openArchiveStream().use { stream ->
                val input = stream as TarArchiveInputStream
                var index = -1
                while (true) {
                    val entry = input.nextEntry ?: break
                    index++
                    if (index in wanted) replaced[index] = entry
                    if (index in plan.removed) continue
                    val item = items.getOrNull(index) ?: throw IOException("TAR: the archive has changed")
                    counter.name = item.name
                    if (entry.isLink) movedTo[Archives.cleanPath(entry.linkName)]?.let { entry.linkName = it }
                    val newName = plan.renamed[index]?.let { it.trimStart('/') + if (item.isDirectory) "/" else "" } ?: entry.name
                    val out = if (entry.isSparse) {
                        // Holes are read as zeros and written as such.
                        TarArchiveEntry(newName).also { attributes(entry, it); it.size = entry.realSize; it.setModTime(entry.lastModifiedDate) }
                    } else {
                        entry.also { if (index in plan.renamed) it.name = newName }
                    }
                    tar.putArchiveEntry(out)
                    if (!item.isDirectory) copy(input, counter::add) { b, n -> tar.write(b, 0, n) }
                    tar.closeArchiveEntry()
                }
            }
            for (a in plan.added) {
                counter.name = a.path.substringAfterLast('/')
                val entry = TarArchiveEntry(a.path.trimStart('/') + if (a.isDirectory) "/" else "")
                a.replaces?.let { replaced[it] }?.let { attributes(it, entry) }
                entry.setModTime(if (a.lastModified > 0) a.lastModified else System.currentTimeMillis())
                if (a.isDirectory) {
                    tar.putArchiveEntry(entry)
                } else {
                    // The size stands before the data, so it has to be known first.
                    val counted = if (a.size >= 0) null else File.createTempFile("add", ".tmp").also { t -> a.open().use { i -> t.outputStream().use { i.copyTo(it) } } }
                    try {
                        entry.size = counted?.length() ?: a.size
                        tar.putArchiveEntry(entry)
                        (counted?.inputStream() ?: a.open()).use { input -> copy(input, counter::add) { b, n -> tar.write(b, 0, n) } }
                    } finally {
                        counted?.delete()
                    }
                }
                tar.closeArchiveEntry()
            }
            tar.finish()
            when (packed) {
                is GzipCompressorOutputStream -> packed.finish()
                is BZip2CompressorOutputStream -> packed.finish()
                is XZOutputStream -> packed.finish()
            }
        }
    }

    private fun attributes(from: TarArchiveEntry, to: TarArchiveEntry) {
        to.mode = from.mode
        to.setUserId(from.longUserId)
        to.setGroupId(from.longGroupId)
        to.userName = from.userName
        to.groupName = from.groupName
    }
}
