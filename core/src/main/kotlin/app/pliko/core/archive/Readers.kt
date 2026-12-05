package app.pliko.core.archive

import app.pliko.core.fs.PasswordRequiredException
import com.github.junrar.exception.CrcErrorException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.WrongPasswordException
import com.github.junrar.rarfile.FileHeader
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader as ZipHeader
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.ArchiveStreamFactory
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

internal class ZipReader(file: File, private val password: String?) : ArchiveReader {
    override val format = ArchiveFormat.ZIP
    private val zip = ZipFile(file, password?.toCharArray())

    override val items: List<ArchiveItem> by lazy {
        zip.fileHeaders.map {
            ArchiveItem(
                path = Archives.cleanPath(it.fileName),
                isDirectory = it.isDirectory,
                size = it.uncompressedSize,
                lastModified = it.lastModifiedTimeEpoch,
                encrypted = it.isEncrypted,
                handle = it,
            )
        }
    }

    override fun open(item: ArchiveItem): InputStream {
        val h = item.handle as ZipHeader
        if (h.isEncrypted && password.isNullOrEmpty()) throw PasswordRequiredException(false)
        return try {
            val stream = zip.getInputStream(h)
            object : FilterInputStream(stream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                    super.read(b, off, len)
                } catch (e: ZipException) {
                    if (e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH && h.isEncrypted) {
                        throw PasswordRequiredException(true)
                    }
                    throw e
                }
            }
        } catch (e: ZipException) {
            if (e.type == ZipException.Type.WRONG_PASSWORD) throw PasswordRequiredException(true)
            throw e
        }
    }

    override fun close() = zip.close()
}

internal class SevenZReader(private val file: File, private val password: String?) : ArchiveReader {
    override val format = ArchiveFormat.SEVEN_Z
    private val hasPassword = !password.isNullOrEmpty()
    private val sevenZ: SevenZFile = openFile()

    private fun openFile(): SevenZFile = try {
        SevenZFile.builder().setFile(file).apply { if (hasPassword) setPassword(password!!.toCharArray()) }.get()
    } catch (e: org.apache.commons.compress.PasswordRequiredException) {
        throw PasswordRequiredException(false)
    } catch (e: IOException) {
        if (hasPassword && isProbablyPasswordError(e)) throw PasswordRequiredException(true) else throw e
    }

    override val items: List<ArchiveItem> by lazy {
        sevenZ.entries.map {
            ArchiveItem(
                path = Archives.cleanPath(it.name ?: "data"),
                isDirectory = it.isDirectory,
                size = it.size,
                lastModified = if (it.hasLastModifiedDate) it.lastModifiedDate.time else 0L,
                handle = it,
            )
        }
    }

    override fun open(item: ArchiveItem): InputStream {
        val stream = try {
            sevenZ.getInputStream(item.handle as SevenZArchiveEntry)
        } catch (e: org.apache.commons.compress.PasswordRequiredException) {
            throw PasswordRequiredException(false)
        }
        return object : FilterInputStream(stream) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                super.read(b, off, len)
            } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                throw PasswordRequiredException(false)
            } catch (e: IOException) {
                if (hasPassword && isProbablyPasswordError(e)) throw PasswordRequiredException(true) else throw e
            }
            override fun close() {} // owned by SevenZFile
        }
    }

    override fun forEach(filter: (ArchiveItem) -> Boolean, visit: (ArchiveItem, InputStream?) -> Unit) {
        // Sequential access on a fresh handle is much faster for solid archives.
        val list = items
        val seq = openFile()
        seq.use { forEachSequential(it, list, filter, visit) }
    }

    private fun forEachSequential(sevenZ: SevenZFile, list: List<ArchiveItem>, filter: (ArchiveItem) -> Boolean, visit: (ArchiveItem, InputStream?) -> Unit) {
        var index = 0
        while (true) {
            val entry = try {
                sevenZ.nextEntry ?: break
            } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                throw PasswordRequiredException(false)
            }
            val item = list.getOrNull(index++) ?: break
            if (item.path != Archives.cleanPath(entry.name ?: "data")) continue
            if (!filter(item)) continue
            if (item.isDirectory) {
                visit(item, null)
                continue
            }
            val input = object : InputStream() {
                override fun read(): Int = sevenZ.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                    sevenZ.read(b, off, len)
                } catch (e: org.apache.commons.compress.PasswordRequiredException) {
                    throw PasswordRequiredException(false)
                } catch (e: IOException) {
                    if (hasPassword && isProbablyPasswordError(e)) throw PasswordRequiredException(true) else throw e
                }
            }
            visit(item, input)
        }
    }

    override fun close() = sevenZ.close()
}

internal fun isProbablyPasswordError(e: Throwable): Boolean {
    val m = (e.message ?: "").lowercase()
    return "password" in m || "checksum" in m || "crc" in m || "corrupt" in m || e is java.util.zip.DataFormatException ||
        e.cause?.let { isProbablyPasswordError(it) } == true || e is org.tukaani.xz.CorruptedInputException
}

internal class RarReader(file: File, private val password: String?) : ArchiveReader {
    override val format = ArchiveFormat.RAR
    private val rar = try {
        com.github.junrar.Archive(file, password)
    } catch (e: UnsupportedRarEncryptedException) {
        throw PasswordRequiredException(false)
    } catch (e: WrongPasswordException) {
        throw PasswordRequiredException(true)
    } catch (e: com.github.junrar.exception.RarException) {
        if (password.isNullOrEmpty() && e.message?.contains("encrypt", true) == true) throw PasswordRequiredException(false)
        throw IOException("RAR: ${e.message ?: e.javaClass.simpleName}", e)
    }

    init {
        if (rar.isEncrypted && password.isNullOrEmpty()) {
            rar.close()
            throw PasswordRequiredException(false)
        }
    }

    override val items: List<ArchiveItem> by lazy {
        rar.fileHeaders.map {
            ArchiveItem(
                path = Archives.cleanPath(it.fileName),
                isDirectory = it.isDirectory,
                size = it.fullUnpackSize,
                lastModified = it.mTime?.time ?: 0L,
                encrypted = it.isEncrypted,
                handle = it,
            )
        }
    }

    override fun open(item: ArchiveItem): InputStream {
        val h = item.handle as FileHeader
        if (h.isEncrypted && password.isNullOrEmpty()) throw PasswordRequiredException(false)
        // junrar's getInputStream uses a pipe thread; extracting into memory/temp is more robust.
        val tmp = File.createTempFile("rar", ".tmp")
        try {
            tmp.outputStream().use { out -> rar.extractFile(h, out) }
        } catch (e: Exception) {
            tmp.delete()
            if (h.isEncrypted && (e is CrcErrorException || e is WrongPasswordException || isProbablyPasswordError(e))) throw PasswordRequiredException(true)
            if (e is UnsupportedRarEncryptedException) throw PasswordRequiredException(false)
            throw IOException("RAR: ${e.message ?: e.javaClass.simpleName}", e)
        }
        return app.pliko.core.fs.StreamUtils.onClose(FileInputStream(tmp)) { tmp.delete() }
    }

    override fun forEach(filter: (ArchiveItem) -> Boolean, visit: (ArchiveItem, InputStream?) -> Unit) {
        for (item in items) {
            if (!filter(item)) continue
            if (item.isDirectory) visit(item, null) else open(item).use { visit(item, it) }
        }
    }

    override fun close() = rar.close()
}

/** tar, tar.gz, cpio, ar... read sequentially; opening one entry rescans the stream. */
internal class StreamingReader(private val file: File, override val format: ArchiveFormat) : ArchiveReader {

    private fun openArchiveStream(): ArchiveInputStream<*> {
        val raw = BufferedInputStream(FileInputStream(file), 64 * 1024)
        return try {
            when (format) {
                ArchiveFormat.TAR -> TarArchiveInputStream(raw)
                ArchiveFormat.TAR_GZ -> TarArchiveInputStream(GzipCompressorInputStream(raw, true))
                ArchiveFormat.TAR_BZ2 -> TarArchiveInputStream(BZip2CompressorInputStream(raw, true))
                ArchiveFormat.TAR_XZ -> TarArchiveInputStream(XZCompressorInputStream(raw, true))
                ArchiveFormat.CPIO -> ArchiveStreamFactory().createArchiveInputStream(ArchiveStreamFactory.CPIO, raw)
                ArchiveFormat.AR -> ArchiveStreamFactory().createArchiveInputStream(ArchiveStreamFactory.AR, raw)
                ArchiveFormat.ARJ -> ArchiveStreamFactory().createArchiveInputStream(ArchiveStreamFactory.ARJ, raw)
                else -> ArchiveStreamFactory().createArchiveInputStream(raw)
            }
        } catch (e: Exception) {
            raw.close()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    override val items: List<ArchiveItem> by lazy {
        val out = mutableListOf<ArchiveItem>()
        openArchiveStream().use { s ->
            var index = 0
            while (true) {
                val e = s.nextEntry ?: break
                out += ArchiveItem(Archives.cleanPath(e.name), e.isDirectory, e.size.coerceAtLeast(0), e.lastModifiedDate?.time ?: 0L, handle = index++)
            }
        }
        out
    }

    override fun open(item: ArchiveItem): InputStream {
        val s = openArchiveStream()
        var index = 0
        while (true) {
            val e = s.nextEntry ?: break
            if (index++ == item.handle) return s
        }
        s.close()
        throw IOException("Entry not found: ${item.path}")
    }

    override fun forEach(filter: (ArchiveItem) -> Boolean, visit: (ArchiveItem, InputStream?) -> Unit) {
        val list = items
        openArchiveStream().use { s ->
            var index = 0
            while (true) {
                s.nextEntry ?: break
                val item = list.getOrNull(index++) ?: break
                if (!filter(item)) continue
                visit(item, if (item.isDirectory) null else object : FilterInputStream(s) { override fun close() {} })
            }
        }
    }

    override fun close() {}

    companion object {
        fun containsTar(file: File, format: ArchiveFormat): Boolean = runCatching {
            BufferedInputStream(FileInputStream(file)).use { raw ->
                val dec = decompress(raw, format)
                val block = ByteArray(512)
                var read = 0
                while (read < 512) {
                    val n = dec.read(block, read, 512 - read)
                    if (n < 0) break
                    read += n
                }
                read == 512 && String(block, 257, 5, Charsets.US_ASCII) == "ustar"
            }
        }.getOrDefault(false)

        fun decompress(raw: InputStream, format: ArchiveFormat): InputStream = when (format) {
            ArchiveFormat.GZ -> GzipCompressorInputStream(raw, true)
            ArchiveFormat.BZ2 -> BZip2CompressorInputStream(raw, true)
            ArchiveFormat.XZ -> XZCompressorInputStream(raw, true)
            ArchiveFormat.LZMA -> LZMACompressorInputStream(raw)
            else -> raw
        }
    }
}

/** A plain compressed file (photo.jpg.gz): one entry named without the compression suffix. */
internal class SingleFileReader(private val file: File, name: String, override val format: ArchiveFormat) : ArchiveReader {
    private val inner = name.substringBeforeLast('.').ifEmpty { "data" }

    override val items = listOf(ArchiveItem("/$inner", false, gzipSize(), file.lastModified()))

    /** gzip stores the uncompressed size (mod 2^32) in its last 4 bytes. */
    private fun gzipSize(): Long {
        if (format != ArchiveFormat.GZ || file.length() < 18) return 0L
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(raf.length() - 4)
                val b = ByteArray(4)
                raf.readFully(b)
                (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
            }
        }.getOrDefault(0L)
    }

    override fun open(item: ArchiveItem): InputStream = StreamingReader.decompress(BufferedInputStream(FileInputStream(file), 64 * 1024), format)

    override fun close() {}
}
