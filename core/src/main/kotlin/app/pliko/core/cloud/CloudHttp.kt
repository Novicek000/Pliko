package app.pliko.core.cloud

import app.pliko.core.fs.FileSourceException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Shared plumbing for the REST cloud sources: auth header, retry on 401/429/5xx. */
abstract class CloudHttp(
    protected val tokens: TokenProvider,
    client: OkHttpClient,
    protected val tempDir: File,
) {
    protected val http: OkHttpClient = client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    protected fun call(build: (String) -> Request): Response {
        var attempt = 0
        var force = false
        while (true) {
            val req = build(tokens.token(force))
            val resp = try {
                http.newCall(req).execute()
            } catch (e: IOException) {
                if (++attempt >= 3) throw FileSourceException("Cloud: ${e.message}", e)
                Thread.sleep(500L * attempt)
                continue
            }
            when {
                resp.code == 401 && !force -> { resp.close(); force = true }
                (resp.code == 429 || resp.code >= 500) && attempt < 3 -> {
                    val wait = resp.header("Retry-After")?.toLongOrNull()?.coerceAtMost(10) ?: (attempt + 1L)
                    resp.close()
                    attempt++
                    Thread.sleep(wait * 1000)
                }
                else -> return resp
            }
        }
    }

    protected fun Response.jsonOrThrow(what: String): JsonObject = use { resp ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw FileSourceException("$what: HTTP ${resp.code} ${text.take(300)}")
        if (text.isBlank()) JsonObject(emptyMap()) else OAuth.json.parseToJsonElement(text).jsonObject
    }

    protected fun Response.checkOk(what: String) = use { resp ->
        if (!resp.isSuccessful) throw FileSourceException("$what: HTTP ${resp.code} ${resp.body?.string().orEmpty().take(300)}")
    }

    /** Output stream that buffers into a temp file and runs [upload] on close. */
    protected fun bufferedUpload(upload: (File) -> Unit): OutputStream {
        tempDir.mkdirs()
        val tmp = File.createTempFile("cloud", ".tmp", tempDir)
        return object : FilterOutputStream(FileOutputStream(tmp)) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                try {
                    out.close()
                    upload(tmp)
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    protected fun JsonElement?.str(): String? = (this as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    protected fun JsonElement?.long(): Long? = (this as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
}

data class CloudQuota(val used: Long, val total: Long)
data class CloudAccountInfo(val name: String, val email: String, val quota: CloudQuota?)
