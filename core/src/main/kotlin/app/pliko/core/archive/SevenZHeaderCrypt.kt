package app.pliko.core.archive

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hides the file names of a finished .7z behind [password] ("Encrypt file names" in 7-Zip). Commons Compress
 * reads such archives but cannot write them; without this an edited archive would give its file names away.
 */
internal object SevenZHeaderCrypt {
    private const val START = 32
    private const val CYCLES = 19

    fun encryptNames(file: File, password: String) = RandomAccessFile(file, "rw").use { raf ->
        val start = ByteArray(START).also { raf.readFully(it) }
        val s = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN)
        val offset = s.getLong(12)
        val size = s.getLong(20)
        if (size == 0L) return@use // an empty archive has no names
        val header = ByteArray(Math.toIntExact(size)).also { raf.seek(START + offset); raf.readFully(it) }

        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(password), "AES"), IvParameterSpec(iv))
        val packed = cipher.doFinal(header.copyOf((header.size + 15) / 16 * 16))

        val h = ByteArrayOutputStream()
        fun b(vararg v: Int) = v.forEach { h.write(it) }
        b(0x17) // encoded header
        b(0x06); h.write(number(offset)); b(1, 0x09); h.write(number(packed.size.toLong())); b(0x00) // one packed stream
        b(0x07, 0x0B, 1, 0) // one folder, described here
        b(1, 0x24, 0x06, 0xF1, 0x07, 0x01) // one coder with properties: AES-256 + SHA-256
        b(18, 0x40 or CYCLES, 0x0F); h.write(iv) // no salt, 16 bytes of IV
        b(0x0C); h.write(number(size))
        b(0x0A, 1); h.write(int(crc(header)))
        b(0x00, 0x00)
        val encoded = h.toByteArray()

        raf.seek(START + offset)
        raf.write(packed)
        raf.write(encoded)
        raf.setLength(raf.filePointer)
        s.putLong(12, offset + packed.size).putLong(20, encoded.size.toLong()).putInt(28, crc(encoded).toInt())
        s.putInt(8, crc(start.copyOfRange(12, START)).toInt())
        raf.seek(0)
        raf.write(start)
    }

    private fun key(password: String): ByteArray {
        val pw = password.toByteArray(Charsets.UTF_16LE)
        val digest = MessageDigest.getInstance("SHA-256")
        val counter = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until (1L shl CYCLES)) {
            digest.update(pw)
            counter.putLong(0, i)
            digest.update(counter.array())
        }
        return digest.digest()
    }

    private fun crc(data: ByteArray): Long = CRC32().also { it.update(data) }.value
    private fun int(v: Long): ByteArray = ByteArray(4) { (v shr (8 * it)).toByte() }

    /** 7z's variable-length number, always in its longest form (a marker and eight bytes). */
    private fun number(v: Long): ByteArray = byteArrayOf(0xFF.toByte()) + ByteArray(8) { (v shr (8 * it)).toByte() }
}
