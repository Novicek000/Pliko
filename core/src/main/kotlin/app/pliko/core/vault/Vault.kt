package app.pliko.core.vault

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@Serializable
data class VaultItem(
    val id: String,
    val name: String,
    /** Where the file came from, used by "Move out". */
    val originalPath: String,
    val size: Long,
    val lastModified: Long,
    val addedAt: Long,
)

@Serializable
private data class VaultMeta(
    val version: Int = 1,
    val salt: String,
    val iterations: Int,
    /** Master key sealed with the password-derived key. */
    val wrappedKey: String,
    val hint: String = "",
)

@Serializable
private data class VaultIndex(val items: List<VaultItem> = emptyList())

/**
 * "Sejf prywatny": files are encrypted with a random master key, which is itself sealed with a
 * key derived from the user's password (PBKDF2). Names and original paths live in an encrypted
 * index, so nothing about the content is visible on disk.
 */
class Vault(private val dir: File, private val iterations: Int = 150_000) {
    private val json = Json { ignoreUnknownKeys = true }
    private val metaFile = File(dir, "vault.json")
    private val indexFile = File(dir, "index.bin")
    private val dataDir = File(dir, "data")

    @Volatile private var key: SecretKey? = null
    private var index = VaultIndex()

    val isSetUp: Boolean get() = metaFile.exists()
    val isUnlocked: Boolean get() = key != null
    val hint: String get() = runCatching { json.decodeFromString<VaultMeta>(metaFile.readText()).hint }.getOrDefault("")

    @Synchronized
    fun setUp(password: CharArray, hint: String = "") {
        check(!isSetUp) { "Vault already exists" }
        dir.mkdirs()
        dataDir.mkdirs()
        val master = VaultCrypto.newKey()
        writeMeta(master, password, hint)
        key = master
        index = VaultIndex()
        saveIndex()
    }

    private fun writeMeta(master: SecretKey, password: CharArray, hint: String) {
        val salt = VaultCrypto.randomBytes(16)
        val kek = VaultCrypto.deriveKey(password, salt, iterations)
        val meta = VaultMeta(
            salt = b64(salt),
            iterations = iterations,
            wrappedKey = b64(VaultCrypto.seal(kek, master.encoded)),
            hint = hint,
        )
        val tmp = File(dir, "vault.json.tmp")
        tmp.writeText(json.encodeToString(meta))
        if (!tmp.renameTo(metaFile)) {
            metaFile.delete()
            tmp.renameTo(metaFile)
        }
    }

    /** Returns false for a wrong password. */
    @Synchronized
    fun unlock(password: CharArray): Boolean {
        val meta = json.decodeFromString<VaultMeta>(metaFile.readText())
        val kek = VaultCrypto.deriveKey(password, unb64(meta.salt), meta.iterations)
        val master = runCatching { VaultCrypto.open(kek, unb64(meta.wrappedKey)) }.getOrNull() ?: return false
        key = SecretKeySpec(master, "AES")
        loadIndex()
        return true
    }

    /** Unlock with the raw master key (kept by the app behind biometrics). */
    @Synchronized
    fun unlockWithKey(raw: ByteArray): Boolean {
        val k = SecretKeySpec(raw, "AES")
        if (indexFile.exists() && runCatching { VaultCrypto.open(k, indexFile.readBytes()) }.isFailure) return false
        key = k
        loadIndex()
        return true
    }

    fun exportKey(): ByteArray = requireKey().encoded

    @Synchronized
    fun lock() {
        key = null
        index = VaultIndex()
    }

    @Synchronized
    fun changePassword(old: CharArray, new: CharArray, hint: String = this.hint): Boolean {
        if (!unlock(old)) return false
        writeMeta(requireKey(), new, hint)
        return true
    }

    private fun requireKey(): SecretKey = key ?: throw FileSourceException("Vault is locked")

    private fun loadIndex() {
        index = if (indexFile.exists()) json.decodeFromString(String(VaultCrypto.open(requireKey(), indexFile.readBytes()), Charsets.UTF_8)) else VaultIndex()
    }

    private fun saveIndex() {
        val tmp = File(dir, "index.bin.tmp")
        tmp.writeBytes(VaultCrypto.seal(requireKey(), json.encodeToString(index).toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(indexFile)) {
            indexFile.delete()
            tmp.renameTo(indexFile)
        }
    }

    @Synchronized
    fun items(): List<VaultItem> {
        requireKey()
        return index.items
    }

    private fun dataFile(item: VaultItem) = File(dataDir, item.id)

    /** Encrypts [input] into the vault. The caller deletes the original afterwards. */
    fun add(name: String, originalPath: String, lastModified: Long, input: InputStream, onBytes: (Long) -> Unit = {}): VaultItem {
        val k = requireKey()
        dataDir.mkdirs()
        val id = UUID.randomUUID().toString()
        val target = File(dataDir, id)
        var size = 0L
        try {
            VaultCrypto.EncryptingOutputStream(FileOutputStream(target), k).use { out ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    size += n
                    onBytes(n.toLong())
                }
            }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        val item = VaultItem(id, name, originalPath, size, lastModified, System.currentTimeMillis())
        synchronized(this) {
            index = index.copy(items = index.items + item)
            saveIndex()
        }
        return item
    }

    fun open(item: VaultItem, offset: Long = 0): InputStream = VaultCrypto.DecryptingInputStream(dataFile(item), requireKey(), offset)

    @Synchronized
    fun remove(item: VaultItem) {
        requireKey()
        dataFile(item).delete()
        index = index.copy(items = index.items.filterNot { it.id == item.id })
        saveIndex()
    }

    @Synchronized
    fun rename(item: VaultItem, newName: String): VaultItem {
        requireKey()
        val updated = item.copy(name = newName)
        index = index.copy(items = index.items.map { if (it.id == item.id) updated else it })
        saveIndex()
        return updated
    }

    /** Read-only flat view ("/<id>/<name>") used for opening and streaming vault files. */
    fun asFileSource(): FileSource = object : FileSource {
        override val id = "vault"
        override val readOnly = true
        private fun find(path: String): VaultItem? {
            val parts = PathUtils.normalize(path).trim('/').split('/')
            return items().firstOrNull { it.id == parts.firstOrNull() }
        }
        private fun entry(i: VaultItem) = FileEntry(i.name, "/${i.id}/${i.name}", false, i.size, i.lastModified)
        override fun list(path: String) = items().map(::entry)
        override fun stat(path: String): FileEntry? =
            if (PathUtils.normalize(path) == "/") FileEntry("/", "/", true, 0, 0) else find(path)?.let(::entry)
        override fun openInput(path: String): InputStream = openInput(path, 0)
        override fun openInput(path: String, offset: Long): InputStream =
            open(find(path) ?: throw FileSourceException("Not in vault"), offset)
        private fun ro(): Nothing = throw FileSourceException("Vault view is read-only")
        override fun openOutput(path: String): OutputStream = ro()
        override fun createDirectory(path: String): FileEntry = ro()
        override fun createFile(path: String): FileEntry = ro()
        override fun delete(path: String) = ro()
        override fun rename(path: String, newName: String): FileEntry = ro()
    }

    /** Deletes the whole vault (used by "forgot password" after confirmation). */
    @Synchronized
    fun destroy() {
        key = null
        index = VaultIndex()
        dir.deleteRecursively()
    }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)
}
