package app.pliko.core.archive

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Calendar
import java.util.TimeZone

/**
 * Writes an ISO 9660 image with Joliet long names (readable by Windows, macOS, Linux and Pliko).
 * The ISO 9660 tree uses short 8.3 names; the Joliet tree keeps the real names (up to 64 characters).
 */
class IsoWriter(private val volumeName: String) {
    class Node(
        val name: String,
        val isDirectory: Boolean,
        val size: Long = 0,
        val lastModified: Long = 0,
        val open: (() -> InputStream)? = null,
    ) {
        internal val children = mutableListOf<Node>()
        internal var dataLba = 0
        // Per-tree data (0 = ISO 9660, 1 = Joliet).
        internal val dirLba = IntArray(2)
        internal val dirSize = IntArray(2)
        internal val ident = arrayOf(ByteArray(0), ByteArray(0))
        internal var parent: Node? = null
        internal val pathIndex = IntArray(2)
    }

    private val root = Node("", true, lastModified = System.currentTimeMillis())

    /** Adds a file or folder at [path] ("a/b/c.txt"); missing parent folders are created. */
    fun add(path: String, isDirectory: Boolean, size: Long, lastModified: Long, open: (() -> InputStream)?) {
        if (!isDirectory && size >= MAX_FILE) throw IOException("Plik większy niż 4 GB nie mieści się w ISO: $path")
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        var dir = root
        for ((i, part) in parts.withIndex()) {
            val last = i == parts.lastIndex
            val existing = dir.children.firstOrNull { it.name == part }
            dir = when {
                existing != null && existing.isDirectory -> existing
                existing != null -> return
                last && !isDirectory -> {
                    dir.children += Node(part, false, size, lastModified, open).also { it.parent = dir }
                    return
                }
                else -> Node(part, true, lastModified = if (last) lastModified else 0).also { it.parent = dir; dir.children += it }
            }
        }
    }

    fun write(output: File, onBytes: (Long) -> Unit = {}) {
        val dirs = bfs()
        assignIdentifiers(dirs)
        // Directory sizes.
        for (t in 0..1) for (d in dirs) d.dirSize[t] = directorySize(d, t)
        val pathTables = arrayOf(pathTable(dirs, 0, little = true), pathTable(dirs, 1, little = true))
        val pathTablesM = arrayOf(pathTable(dirs, 0, little = false), pathTable(dirs, 1, little = false))

        // Layout.
        var lba = 19
        val ptL = IntArray(2)
        val ptM = IntArray(2)
        for (t in 0..1) {
            ptL[t] = lba; lba += sectors(pathTables[t].size.toLong())
            ptM[t] = lba; lba += sectors(pathTablesM[t].size.toLong())
        }
        for (t in 0..1) for (d in dirs) { d.dirLba[t] = lba; lba += sectors(d.dirSize[t].toLong()) }
        val files = dirs.flatMap { d -> d.children.filter { !it.isDirectory } }
        for (f in files) { f.dataLba = lba; lba += sectors(f.size).coerceAtLeast(if (f.size == 0L) 0 else 1) }
        val totalSectors = lba

        // Path tables refer to directory LBAs, so build them again now that LBAs are known.
        for (t in 0..1) {
            pathTables[t] = pathTable(dirs, t, little = true)
            pathTablesM[t] = pathTable(dirs, t, little = false)
        }

        BufferedOutputStream(FileOutputStream(output), 256 * 1024).use { raw ->
            val out = Counting(raw)
            out.zeros(16 * SECTOR.toLong())
            out.write(volumeDescriptor(1, totalSectors, pathTables[0].size, ptL[0], ptM[0]))
            out.write(volumeDescriptor(2, totalSectors, pathTables[1].size, ptL[1], ptM[1]))
            out.write(ByteArray(SECTOR).also { it[0] = 255.toByte(); "CD001".toByteArray().copyInto(it, 1); it[6] = 1 })
            for (t in 0..1) {
                out.padTo(ptL[t]); out.write(pathTables[t])
                out.padTo(ptM[t]); out.write(pathTablesM[t])
            }
            for (t in 0..1) for (d in dirs) {
                out.padTo(d.dirLba[t])
                out.write(directoryExtent(d, t))
            }
            val buf = ByteArray(128 * 1024)
            for (f in files) {
                out.padTo(f.dataLba)
                var left = f.size
                f.open?.invoke()?.use { input ->
                    while (left > 0) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n)
                        left -= n
                        onBytes(n.toLong())
                    }
                }
                if (left > 0) out.zeros(left) // source shrank: keep the declared size
            }
            out.padTo(totalSectors)
        }
    }

    // ------------------------------------------------------------ tree

    private fun bfs(): List<Node> {
        val out = mutableListOf(root)
        var i = 0
        while (i < out.size) {
            out += out[i].children.filter { it.isDirectory }
            i++
        }
        return out
    }

    private fun assignIdentifiers(dirs: List<Node>) {
        for (d in dirs) {
            val used = HashSet<String>()
            for (c in d.children) {
                c.ident[0] = isoName(c, used).toByteArray(Charsets.US_ASCII)
                c.ident[1] = jolietName(c).toByteArray(Charsets.UTF_16BE)
            }
            // Joliet names must be unique too (they can clash after truncation).
            val seen = HashSet<String>()
            for (c in d.children) {
                var n = String(c.ident[1], Charsets.UTF_16BE)
                var k = 1
                while (!seen.add(n.lowercase())) { n = jolietName(c, "~${k++}") }
                c.ident[1] = n.toByteArray(Charsets.UTF_16BE)
            }
        }
    }

    private fun clean(s: String) = s.uppercase().map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }.joinToString("")

    private fun isoName(n: Node, used: MutableSet<String>): String {
        val base = if (n.isDirectory) n.name else n.name.substringBeforeLast('.', n.name)
        val ext = if (n.isDirectory || !n.name.contains('.')) "" else clean(n.name.substringAfterLast('.')).take(3)
        var stem = clean(base).ifEmpty { "_" }.take(8)
        var k = 1
        fun full() = if (n.isDirectory) stem else "$stem.$ext;1"
        while (!used.add(full())) {
            val suffix = "~${k++}"
            stem = clean(base).ifEmpty { "_" }.take(8 - suffix.length) + suffix
        }
        return full()
    }

    private fun jolietName(n: Node, suffix: String = ""): String {
        val max = 64 - suffix.length
        val name = n.name
        val ext = if (n.isDirectory || !name.contains('.')) "" else "." + name.substringAfterLast('.')
        val stem = name.dropLast(ext.length)
        val short = if (name.length + suffix.length <= 64) stem + suffix + ext
        else stem.take((max - ext.length).coerceAtLeast(1)) + suffix + ext.take(max - 1)
        return short.replace(Regex("[*/:;?\\\\]"), "_")
    }

    private fun sorted(d: Node, t: Int) = d.children.sortedWith { a, b -> compareBytes(a.ident[t], b.ident[t]) }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (c != 0) return c
        }
        return a.size - b.size
    }

    // ------------------------------------------------------------ records

    private fun recordLength(identLen: Int) = 33 + identLen + (if (identLen % 2 == 0) 1 else 0)

    private fun directorySize(d: Node, t: Int): Int {
        var size = 0
        fun add(len: Int) {
            if (size % SECTOR + len > SECTOR) size += SECTOR - size % SECTOR
            size += len
        }
        add(34); add(34)
        for (c in sorted(d, t)) add(recordLength(c.ident[t].size))
        return ((size + SECTOR - 1) / SECTOR) * SECTOR
    }

    private fun directoryExtent(d: Node, t: Int): ByteArray {
        val buf = ByteArray(d.dirSize[t])
        var pos = 0
        fun put(rec: ByteArray) {
            if (pos % SECTOR + rec.size > SECTOR) pos += SECTOR - pos % SECTOR
            rec.copyInto(buf, pos)
            pos += rec.size
        }
        put(record(d, t, byteArrayOf(0)))
        put(record(d.parent ?: d, t, byteArrayOf(1)))
        for (c in sorted(d, t)) put(record(c, t, c.ident[t]))
        return buf
    }

    private fun record(n: Node, t: Int, ident: ByteArray): ByteArray {
        val len = recordLength(ident.size)
        val r = ByteArray(len)
        r[0] = len.toByte()
        val lba = if (n.isDirectory) n.dirLba[t] else n.dataLba
        val size = if (n.isDirectory) n.dirSize[t].toLong() else n.size
        both32(r, 2, lba.toLong())
        both32(r, 10, size)
        dateTime7(n.lastModified).copyInto(r, 18)
        r[25] = if (n.isDirectory) 2 else 0
        both16(r, 28, 1)
        r[32] = ident.size.toByte()
        ident.copyInto(r, 33)
        return r
    }

    private fun pathTable(dirs: List<Node>, t: Int, little: Boolean): ByteArray {
        // Order: by level, then parent number, then identifier (bfs over sorted children gives that).
        val ordered = mutableListOf(root)
        var i = 0
        while (i < ordered.size) {
            ordered += sorted(ordered[i], t).filter { it.isDirectory }
            i++
        }
        ordered.forEachIndexed { idx, d -> d.pathIndex[t] = idx + 1 }
        val out = java.io.ByteArrayOutputStream()
        for (d in ordered) {
            val ident = if (d === root) byteArrayOf(0) else d.ident[t]
            val rec = ByteArray(8 + ident.size + ident.size % 2)
            rec[0] = ident.size.toByte()
            val lba = d.dirLba[t].toLong()
            val parent = (d.parent ?: root).pathIndex[t]
            if (little) { le32(rec, 2, lba); le16(rec, 6, parent) } else { be32(rec, 2, lba); be16(rec, 6, parent) }
            ident.copyInto(rec, 8)
            out.write(rec)
        }
        check(dirs.size == ordered.size)
        return out.toByteArray()
    }

    private fun volumeDescriptor(type: Int, totalSectors: Int, ptSize: Int, ptL: Int, ptM: Int): ByteArray {
        val joliet = type == 2
        val v = ByteArray(SECTOR)
        v[0] = type.toByte()
        "CD001".toByteArray().copyInto(v, 1)
        v[6] = 1
        fun text(offset: Int, len: Int, s: String) {
            if (joliet) {
                for (i in 0 until len / 2) { v[offset + i * 2] = 0; v[offset + i * 2 + 1] = 0x20 }
                s.toByteArray(Charsets.UTF_16BE).take(len - len % 2).toByteArray().copyInto(v, offset)
            } else {
                for (i in 0 until len) v[offset + i] = 0x20
                s.toByteArray(Charsets.US_ASCII).take(len).toByteArray().copyInto(v, offset)
            }
        }
        text(8, 32, "ANDROID")
        text(40, 32, if (joliet) volumeName.take(16) else clean(volumeName).take(32).ifEmpty { "PLIKO" })
        both32(v, 80, totalSectors.toLong())
        if (joliet) { v[88] = '%'.code.toByte(); v[89] = '/'.code.toByte(); v[90] = 'E'.code.toByte() }
        both16(v, 120, 1)
        both16(v, 124, 1)
        both16(v, 128, SECTOR)
        both32(v, 132, ptSize.toLong())
        le32(v, 140, ptL.toLong())
        be32(v, 148, ptM.toLong())
        val t = if (joliet) 1 else 0
        record(root, t, byteArrayOf(0)).copyInto(v, 156)
        text(190, 128, "")
        text(318, 128, "")
        text(446, 128, "")
        text(574, 128, "PLIKO")
        text(702, 37, ""); text(739, 37, ""); text(776, 37, "")
        val now = dateTime17(System.currentTimeMillis())
        now.copyInto(v, 813)
        now.copyInto(v, 830)
        dateTime17(0).copyInto(v, 847)
        dateTime17(0).copyInto(v, 864)
        v[881] = 1
        return v
    }

    // ------------------------------------------------------------ encoding helpers

    private fun utc(millis: Long) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }

    private fun dateTime7(millis: Long): ByteArray {
        val c = utc(if (millis > 0) millis else System.currentTimeMillis())
        return byteArrayOf(
            (c.get(Calendar.YEAR) - 1900).toByte(), (c.get(Calendar.MONTH) + 1).toByte(), c.get(Calendar.DAY_OF_MONTH).toByte(),
            c.get(Calendar.HOUR_OF_DAY).toByte(), c.get(Calendar.MINUTE).toByte(), c.get(Calendar.SECOND).toByte(), 0,
        )
    }

    private fun dateTime17(millis: Long): ByteArray {
        if (millis == 0L) return ByteArray(17).also { for (i in 0 until 16) it[i] = '0'.code.toByte() }
        val c = utc(millis)
        val s = "%04d%02d%02d%02d%02d%02d00".format(
            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND),
        )
        return s.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
    }

    private fun le16(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
    private fun be16(b: ByteArray, o: Int, v: Int) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() }
    private fun le32(b: ByteArray, o: Int, v: Long) { for (i in 0..3) b[o + i] = (v shr (8 * i)).toByte() }
    private fun be32(b: ByteArray, o: Int, v: Long) { for (i in 0..3) b[o + i] = (v shr (8 * (3 - i))).toByte() }
    private fun both16(b: ByteArray, o: Int, v: Int) { le16(b, o, v); be16(b, o + 2, v) }
    private fun both32(b: ByteArray, o: Int, v: Long) { le32(b, o, v); be32(b, o + 4, v) }

    private fun sectors(bytes: Long): Int = ((bytes + SECTOR - 1) / SECTOR).toInt()

    private class Counting(private val out: OutputStream) {
        var pos = 0L
        private val zero = ByteArray(SECTOR * 8)
        fun write(b: ByteArray) = write(b, 0, b.size)
        fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); pos += len }
        fun zeros(n: Long) {
            var left = n
            while (left > 0) {
                val k = minOf(left, zero.size.toLong()).toInt()
                write(zero, 0, k)
                left -= k
            }
        }
        fun padTo(lba: Int) {
            val target = lba.toLong() * SECTOR
            check(pos <= target) { "ISO layout overlap" }
            zeros(target - pos)
        }
    }

    companion object {
        const val SECTOR = 2048
        const val MAX_FILE = 0xFFFFFFFFL
    }
}
