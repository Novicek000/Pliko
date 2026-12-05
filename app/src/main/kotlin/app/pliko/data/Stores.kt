package app.pliko.data

import android.content.Context
import app.pliko.core.cloud.CloudAccount
import app.pliko.core.cloud.OAuthTokens
import app.pliko.core.net.ServerConfig
import app.pliko.core.sync.SyncJob
import app.pliko.core.sync.SyncSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A small JSON-file backed list with a StateFlow, written atomically. */
open class JsonListStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val encode: (T) -> T = { it },
    private val decode: (T) -> T = { it },
) {
    protected val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<T>> = _items

    private fun load(): List<T> = runCatching {
        json.decodeFromString(ListSerializer(serializer), file.readText()).map(decode)
    }.getOrDefault(emptyList())

    @Synchronized
    fun update(transform: (List<T>) -> List<T>) {
        val next = transform(_items.value)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(serializer), next.map(encode)))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        _items.value = next
    }
}

class ServerStore(context: Context) : JsonListStore<ServerConfig>(
    File(context.filesDir, "servers.json"),
    ServerConfig.serializer(),
    encode = { it.copy(password = SecretBox.encrypt(it.password), privateKey = SecretBox.encrypt(it.privateKey)) },
    decode = { it.copy(password = SecretBox.decrypt(it.password), privateKey = SecretBox.decrypt(it.privateKey)) },
) {
    fun save(config: ServerConfig) = update { list -> if (list.any { it.id == config.id }) list.map { if (it.id == config.id) config else it } else list + config }
    fun remove(id: String) = update { list -> list.filterNot { it.id == id } }
}

class CloudStore(context: Context) : JsonListStore<CloudAccount>(
    File(context.filesDir, "cloud.json"),
    CloudAccount.serializer(),
    encode = { a ->
        a.copy(
            password = SecretBox.encrypt(a.password),
            tokens = a.tokens?.let { t -> OAuthTokens(SecretBox.encrypt(t.accessToken), t.refreshToken?.let(SecretBox::encrypt), t.expiresAt) },
        )
    },
    decode = { a ->
        a.copy(
            password = SecretBox.decrypt(a.password),
            tokens = a.tokens?.let { t -> OAuthTokens(SecretBox.decrypt(t.accessToken), t.refreshToken?.let(SecretBox::decrypt), t.expiresAt) },
        )
    },
) {
    fun save(account: CloudAccount) = update { list -> if (list.any { it.id == account.id }) list.map { if (it.id == account.id) account else it } else list + account }
    fun remove(id: String) = update { list -> list.filterNot { it.id == id } }
    fun updateTokens(id: String, tokens: OAuthTokens) = update { list -> list.map { if (it.id == id) it.copy(tokens = tokens) else it } }
}

class SyncStore(private val context: Context) : JsonListStore<SyncJob>(File(context.filesDir, "sync.json"), SyncJob.serializer()) {
    fun save(job: SyncJob) = update { list -> if (list.any { it.id == job.id }) list.map { if (it.id == job.id) job else it } else list + job }
    fun remove(id: String) {
        update { list -> list.filterNot { it.id == id } }
        snapshotFile(id).delete()
    }

    private fun snapshotFile(id: String) = File(context.filesDir, "sync/$id.json")

    fun snapshot(id: String): SyncSnapshot? = runCatching { json.decodeFromString(SyncSnapshot.serializer(), snapshotFile(id).readText()) }.getOrNull()

    fun saveSnapshot(id: String, s: SyncSnapshot) {
        val f = snapshotFile(id)
        f.parentFile?.mkdirs()
        f.writeText(json.encodeToString(SyncSnapshot.serializer(), s))
    }
}
