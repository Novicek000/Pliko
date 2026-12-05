package app.pliko.core.archive

import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Calendar
import java.util.TimeZone

/** ISO 9660 reader with Joliet and Rock Ridge (NM) long names. */
internal class IsoReader(private val file: File) : ArchiveReader {
    override val format = ArchiveFormat.ISO
    private val raf = RandomAccessFile(file, "r")

    private class Extent(val lba: Long, val length: Long)

    override val items: List<ArchiveItem> by lazy { readAll() }

    private fun sector(lba: Long): ByteArray {
        val b = ByteArray(SECTOR)
        raf.seek(lba * SECTOR)
        raf.readFully(b)
        return b
    }

    private fun readAll(): List<ArchiveItem> {
        var primaryRoot: ByteArray? = null
        var jolietRoot: ByteArray? = null
        var lba = 16L
        while (lba < 16 + 64) {
            val s = runCatching { sector(lba) }.getOrNull() ?: break
            if (String(s, 1, 5, Charsets.US_ASCII) != "CD001") throw IOException("Not an ISO 9660 image")
            when (s[0].toInt() and 0xFF) {
                1 -> primaryRoot = s.copyOfRange(156, 156 + 34)
                2 -> {
                    val esc = String(s, 88, 3, Charsets.US_ASCII)
                    if (esc == "%/@" || esc == "%/C" || esc == "%/E") jolietRoot = s.copyOfRange(156, 156 + 34)
                }
                255 -> break
            }
            lba++
        }
        val joliet = jolietRoot != null
        val root = jolietRoot ?: primaryRoot ?: throw IOException("No primary volume descriptor")
        val out = mutableListOf<ArchiveItem>()
        val visited = HashSet<Long>()
        fun walk(dirPath: String, extent: Extent, depth: Int) {
            if (depth > 64 || !visited.add(extent.lba)) return
            var offset = 0L
            while (offset < extent.length) {
                val secIndex = offset / SECTOR
                val data = sector(extent.lba + secIndex)
                var pos = (offset % SECTOR).toInt()
                while (pos < SECTOR) {
                    val len = data[pos].toInt() and 0xFF
                    if (len == 0) break
                    if (pos + len > SECTOR) break
                    val rec = data.copyOfRange(pos, pos + len)
                    pos += len
                    val nameLen = rec[32].toInt() and 0xFF
                    if (nameLen == 1 && (rec[33].toInt() == 0 || rec[33].toInt() == 1)) continue
                    val flags = rec[25].toInt() and 0xFF
                    val isDir = flags and 0x02 != 0
                    var name = if (joliet) String(rec, 33, nameLen, Charsets.UTF_16BE) else String(rec, 33, nameLen, Charsets.ISO_8859_1)
                    if (!joliet) rockRidgeName(rec, nameLen)?.let { name = it }
                    name = name.substringBefore(';').let { if (!isDir && it.endsWith(".")) it.dropLast(1) else it }
                    if (name.isEmpty()) continue
                    val childExtent = Extent(le32(rec, 2), le32(rec, 10))
                    val path = PathUtils.join(dirPath, name)
                    val time = recordTime(rec)
                    out += ArchiveItem(path, isDir, if (isDir) 0 else childExtent.length, time, handle = childExtent)
                    if (isDir) walk(path, childExtent, depth + 1)
                }
                offset = (secIndex + 1) * SECTOR
            }
        }
        walk("/", Extent(le32(root, 2), le32(root, 10)), 0)
        return out
    }

    private fun rockRidgeName(rec: ByteArray, nameLen: Int): String? {
        var p = 33 + nameLen + (if (nameLen % 2 == 0) 1 else 0)
        val sb = StringBuilder()
        var found = false
        while (p + 4 <= rec.size) {
            val sig = String(rec, p, 2, Charsets.US_ASCII)
            val len = rec[p + 2].toInt() and 0xFF
            if (len < 4 || p + len > rec.size) break
            if (sig == "NM" && len > 5) {
                sb.append(String(rec, p + 5, len - 5, Charsets.UTF_8))
                found = true
            }
            p += len
        }
        return if (found) sb.toString() else null
    }

    private fun recordTime(rec: ByteArray): Long = runCatching {
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(1900 + (rec[18].toInt() and 0xFF), (rec[19].toInt() and 0xFF) - 1, rec[20].toInt() and 0xFF, rec[21].toInt() and 0xFF, rec[22].toInt() and 0xFF, rec[23].toInt() and 0xFF)
        }.timeInMillis - rec[24].toLong() * 15 * 60 * 1000
    }.getOrDefault(0L)

    private fun le32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)

    override fun open(item: ArchiveItem): InputStream {
        val e = item.handle as Extent
        val input = file.inputStream()
        StreamUtils.skipFully(input, e.lba * SECTOR)
        return StreamUtils.onClose(StreamUtils.limit(input, e.length)) { input.close() }
    }

    override fun close() = raf.close()

    companion object {
        const val SECTOR = 2048
    }
}
