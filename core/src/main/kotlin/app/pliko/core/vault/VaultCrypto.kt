package app.pliko.core.vault

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chunked AES-256-GCM. File layout: "PLKV1" | 8-byte nonce prefix | chunks.
 * Each chunk is CHUNK plaintext bytes (the last may be shorter) + 16-byte tag. The chunk nonce is
 * prefix + chunk index, and the AAD marks the final chunk so truncation is detected.
 * Chunking allows random access, which video playback from the vault needs.
 */
object VaultCrypto {
    const val CHUNK = 64 * 1024
    private const val TAG = 16
    private val MAGIC = "PLKV1".toByteArray(Charsets.US_ASCII)
    const val HEADER = 5 + 8
    private val random = SecureRandom()

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    fun newKey(): SecretKey = SecretKeySpec(randomBytes(32), "AES")

    fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    /** Small one-shot AES-GCM blobs (wrapped keys, the index): nonce(12) | ciphertext+tag. */
    fun seal(key: SecretKey, plain: ByteArray): ByteArray {
        val nonce = randomBytes(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        return nonce + c.doFinal(plain)
    }

    fun open(key: SecretKey, sealed: ByteArray): ByteArray {
        if (sealed.size < 12 + TAG) throw IOException("Corrupted data")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        return c.doFinal(sealed, 12, sealed.size - 12)
    }

    private fun chunkNonce(prefix: ByteArray, index: Long): ByteArray =
        ByteBuffer.allocate(12).put(prefix).putInt(index.toInt()).array()

    private fun aad(last: Boolean) = byteArrayOf(if (last) 1 else 0)

    fun encryptedSize(plainSize: Long): Long {
        val chunks = if (plainSize == 0L) 1 else (plainSize + CHUNK - 1) / CHUNK
        return HEADER + plainSize + chunks * TAG
    }

    fun plainSize(encryptedSize: Long): Long {
        val body = encryptedSize - HEADER
        val full = body / (CHUNK + TAG)
        val rest = body % (CHUNK + TAG)
        return full * CHUNK + (rest - TAG).coerceAtLeast(0)
    }

    /** Encrypting stream: write plaintext, close to finish. */
    class EncryptingOutputStream(private val out: OutputStream, private val key: SecretKey) : OutputStream() {
        private val prefix = randomBytes(8)
        private val buffer = ByteArray(CHUNK)
        private var filled = 0
        private var index = 0L
        private var closed = false

        init {
            out.write(MAGIC)
            out.write(prefix)
        }

        private fun flushChunk(last: Boolean) {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, chunkNonce(prefix, index)))
            c.updateAAD(aad(last))
            out.write(c.doFinal(buffer, 0, filled))
            index++
            filled = 0
        }

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var l = len
            while (l > 0) {
                if (filled == CHUNK) flushChunk(last = false)
                val n = minOf(l, CHUNK - filled)
                System.arraycopy(b, o, buffer, filled, n)
                filled += n
                o += n
                l -= n
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            flushChunk(last = true)
            out.close()
        }
    }

    /** Random-access decrypting stream over an encrypted file. */
    class DecryptingInputStream(file: java.io.File, private val key: SecretKey, startOffset: Long = 0) : InputStream() {
        private val raf = RandomAccessFile(file, "r")
        private val prefix = ByteArray(8)
        private val plainLength: Long
        private val chunkCount: Long
        private var position = startOffset
        private var current: ByteArray? = null
        private var currentIndex = -1L

        init {
            val magic = ByteArray(5)
            raf.readFully(magic)
            if (!magic.contentEquals(MAGIC)) {
                raf.close()
                throw IOException("Not a vault file")
            }
            raf.readFully(prefix)
            plainLength = plainSize(raf.length())
            chunkCount = if (plainLength == 0L) 1 else (plainLength + CHUNK - 1) / CHUNK
        }

        val length: Long get() = plainLength

        private fun load(index: Long): ByteArray {
            if (index == currentIndex) return current!!
            val last = index == chunkCount - 1
            val plainLen = if (last) (plainLength - index * CHUNK).toInt() else CHUNK
            val enc = ByteArray(plainLen + TAG)
            raf.seek(HEADER + index * (CHUNK + TAG))
            try {
                raf.readFully(enc)
            } catch (e: EOFException) {
                throw IOException("Vault file is truncated", e)
            }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, chunkNonce(prefix, index)))
            c.updateAAD(aad(last))
            val plain = try {
                c.doFinal(enc)
            } catch (e: Exception) {
                throw IOException("Vault file is damaged", e)
            }
            current = plain
            currentIndex = index
            return plain
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (position >= plainLength) return -1
            val index = position / CHUNK
            val chunk = load(index)
            val inChunk = (position - index * CHUNK).toInt()
            val n = minOf(len, chunk.size - inChunk)
            System.arraycopy(chunk, inChunk, b, off, n)
            position += n
            return n
        }

        override fun skip(n: Long): Long {
            val k = n.coerceIn(0, plainLength - position)
            position += k
            return k
        }

        override fun available(): Int = (plainLength - position).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

        override fun close() = raf.close()
    }
}
