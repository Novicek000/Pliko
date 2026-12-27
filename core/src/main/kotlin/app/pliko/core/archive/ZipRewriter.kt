package app.pliko.core.archive

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A zip file (or the end of one that is still in memory) read at any position. */
internal interface ZipBytes {
    val length: Long
    fun read(pos: Long, count: Int): ByteArray
}

internal class ZipFileBytes(private val raf: RandomAccessFile) : ZipBytes {
    override val length: Long = raf.length()
    override fun read(pos: Long, count: Int): ByteArray {
        if (pos < 0 || count < 0 || pos + count > length) throw IOException("ZIP: damaged file")
        return ByteArray(count).also { raf.seek(pos); raf.readFully(it) }
    }
}

/** [data] stands at [start] of a zip whose earlier part is not available. */
internal class ZipTailBytes(private val start: Long, private val data: ByteArray) : ZipBytes {
    override val length: Long get() = start + data.size
    override fun read(pos: Long, count: Int): ByteArray {
        val from = pos - start
        if (from < 0 || from + count > data.size) throw EOFException()
        return data.copyOfRange(from.toInt(), from.toInt() + count)
    }
}

private fun ByteArray.le(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(at: Int): Int = getShort(at).toInt() and 0xFFFF
private fun ByteBuffer.u32(at: Int): Long = getInt(at).toLong() and MAX32

private const val MAX32 = 0xFFFFFFFFL
private const val MAX16 = 0xFFFF
private const val ZIP64 = 0x0001
/** "Info-ZIP Unicode Path": a second copy of the name. */
private const val UNICODE_PATH = 0x7075
private const val UTF8_FLAG = 0x0800

/** One entry of the central directory, kept as it is in the file; only its name and place can change. */
internal class ZipRecord(private val fixed: ByteArray, var name: ByteArray, private val extra: ByteArray, private val comment: ByteArray, shift: Long) {
    /** Where the entry's data (its local header) starts. */
    var offset: Long
    private var renamed = false

    init {
        val b = fixed.le()
        var at = b.u32(42)
        if (at == MAX32) {
            // The real value is in the zip64 field, after the sizes that did not fit either.
            val z = extras().firstOrNull { it.first == ZIP64 }?.second?.le() ?: throw IOException("ZIP: damaged entry")
            val skip = (if (b.u32(24) == MAX32) 8 else 0) + (if (b.u32(20) == MAX32) 8 else 0)
            if (z.capacity() < skip + 8) throw IOException("ZIP: damaged entry")
            at = z.getLong(skip)
        }
        offset = at + shift
    }

    val isDirectory: Boolean get() = name.lastOrNull() == '/'.code.toByte()

    fun rename(newName: String) {
        name = newName.toByteArray(Charsets.UTF_8)
        if (name.size > MAX16) throw IOException("ZIP: name too long")
        val b = fixed.le()
        b.putShort(8, (b.u16(8) or UTF8_FLAG).toShort())
        renamed = true
    }

    /** Takes over what [old] says about the file besides its contents (Unix permissions, attributes). */
    fun attributesFrom(old: ZipRecord) {
        old.fixed.copyInto(fixed, 5, 5, 6)
        old.fixed.copyInto(fixed, 38, 38, 42)
    }

    private fun extras(): List<Pair<Int, ByteArray>> {
        val out = mutableListOf<Pair<Int, ByteArray>>()
        val b = extra.le()
        var i = 0
        while (i + 4 <= extra.size) {
            val size = b.u16(i + 2)
            if (i + 4 + size > extra.size) break
            out += b.u16(i) to extra.copyOfRange(i + 4, i + 4 + size)
            i += 4 + size
        }
        return out
    }

    /** The local header at the start of the entry's data, with the new name when it was renamed. */
    fun localHeader(old: ByteArray): ByteArray {
        if (!renamed) return old
        val out = old.copyOf()
        val b = out.le()
        b.putShort(6, (b.u16(6) or UTF8_FLAG).toShort())
        b.putShort(26, name.size.toShort())
        return out + name
    }

    fun write(out: OutputStream) {
        val head = fixed.copyOf()
        val b = head.le()
        val big = offset >= MAX32
        val wide = mutableListOf<Long>()
        val old64 = extras().firstOrNull { it.first == ZIP64 }?.second?.le()
        var at = 0
        for (field in intArrayOf(24, 20)) if (b.u32(field) == MAX32 && old64 != null && old64.capacity() >= at + 8) {
            wide += old64.getLong(at)
            at += 8
        }
        if (big) wide += offset
        b.putInt(42, if (big) -1 else offset.toInt())
        b.putShort(34, 0)
        val fields = ByteArrayOutputStream()
        fun field(id: Int, data: ByteArray) {
            val h = ByteArray(4).also { it.le().putShort(0, id.toShort()).putShort(2, data.size.toShort()) }
            fields.write(h)
            fields.write(data)
        }
        if (old64 == null && !big && !renamed) fields.write(extra) else {
            if (wide.isNotEmpty()) {
                field(ZIP64, ByteArray(wide.size * 8).also { d -> wide.forEachIndexed { i, v -> d.le().putLong(i * 8, v) } })
                if (b.u16(6) and 0xFF < 45) b.putShort(6, ((b.u16(6) and 0xFF00) or 45).toShort())
            }
            extras().filter { it.first != ZIP64 && !(renamed && it.first == UNICODE_PATH) }.forEach { field(it.first, it.second) }
        }
        b.putShort(28, name.size.toShort())
        b.putShort(30, fields.size().toShort())
        out.write(head)
        out.write(name)
        fields.writeTo(out)
        out.write(comment)
    }
}

/**
 * The list of entries at the end of a zip. Reading and writing it directly lets [ArchiveEditor] copy packed
 * (also encrypted) entries as they are: renaming one file of a big archive does not repack the others.
 */
internal class ZipDirectory(val records: List<ZipRecord>, val comment: ByteArray, /** Where the entries' data ends. */ val dataEnd: Long) {

    /** Writes the directory at [position] of [out]. */
    fun write(out: OutputStream, position: Long) {
        val body = ByteArrayOutputStream()
        records.forEach { it.write(body) }
        body.writeTo(out)
        val size = body.size().toLong()
        val count = records.size.toLong()
        if (count >= MAX16 || size >= MAX32 || position >= MAX32) {
            val b = ByteArray(56 + 20).le()
            b.putInt(0, END64).putLong(4, 44).putShort(12, 45).putShort(14, 45)
            b.putLong(24, count).putLong(32, count).putLong(40, size).putLong(48, position)
            b.putInt(56, LOCATOR64).putLong(64, position + size).putInt(72, 1)
            out.write(b.array())
        }
        val b = ByteArray(22).le()
        b.putInt(0, END)
        b.putShort(8, count.coerceAtMost(MAX16.toLong()).toShort()).putShort(10, count.coerceAtMost(MAX16.toLong()).toShort())
        b.putInt(12, size.coerceAtMost(MAX32).toInt()).putInt(16, position.coerceAtMost(MAX32).toInt())
        b.putShort(20, comment.size.toShort())
        out.write(b.array())
        out.write(comment)
    }

    companion object {
        const val LOCAL = 0x04034b50
        private const val CENTRAL = 0x02014b50
        private const val END = 0x06054b50
        private const val END64 = 0x06064b50
        private const val LOCATOR64 = 0x07064b50

        fun read(bytes: ZipBytes, tailStart: Long = 0): ZipDirectory {
            // The end record is last, followed only by the archive's comment.
            val from = maxOf(tailStart, bytes.length - 22 - MAX16)
            if (bytes.length - from < 22) throw IOException("ZIP: damaged file")
            val tail = bytes.read(from, (bytes.length - from).toInt())
            val t = tail.le()
            var i = tail.size - 22
            while (i >= 0 && !(t.getInt(i) == END && i + 22 + t.u16(i + 20) <= tail.size)) i--
            if (i < 0) throw IOException("ZIP: damaged file")
            val comment = tail.copyOfRange(i + 22, i + 22 + t.u16(i + 20))
            var end = from + i
            var count = t.u16(i + 10).toLong()
            var size = t.u32(i + 12)
            var start = t.u32(i + 16)
            var disk = t.u16(i + 4)
            if (end - 20 >= tailStart) {
                val loc = bytes.read(end - 20, 20).le()
                if (loc.getInt(0) == LOCATOR64) {
                    // In a file with something in front of the zip the written position is off: look right before the locator too.
                    val at = listOf(loc.getLong(8), end - 20 - 56).firstOrNull {
                        it >= tailStart && it + 56 <= bytes.length && bytes.read(it, 4).le().getInt(0) == END64
                    } ?: throw IOException("ZIP: damaged file")
                    val e = bytes.read(at, 56).le()
                    count = e.getLong(32)
                    size = e.getLong(40)
                    start = e.getLong(48)
                    disk = e.getInt(16)
                    end = at
                }
            }
            if (disk != 0) throw IOException("ZIP: archives split into parts cannot be changed")
            // A self-extracting archive has a program in front; offsets may not count it.
            val shift = end - size - start
            if (size > Int.MAX_VALUE || shift < 0) throw IOException("ZIP: damaged file")
            val dir = bytes.read(start + shift, size.toInt())
            val d = dir.le()
            val records = ArrayList<ZipRecord>()
            var p = 0
            while (records.size < count) {
                if (p + 46 > dir.size || d.getInt(p) != CENTRAL) throw IOException("ZIP: damaged file")
                val n = d.u16(p + 28)
                val x = d.u16(p + 30)
                val c = d.u16(p + 32)
                if (p + 46 + n + x + c > dir.size) throw IOException("ZIP: damaged file")
                var q = p + 46
                fun take(len: Int) = dir.copyOfRange(q, q + len).also { q += len }
                records += ZipRecord(dir.copyOfRange(p, p + 46), take(n), take(x), take(c), shift)
                p = q
            }
            return ZipDirectory(records, comment, start + shift)
        }
    }
}
