package app.pliko.core.cloud

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import app.pliko.core.net.HttpDates
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URLEncoder

/** OneDrive (personal and business) through Microsoft Graph, addressed by path. */
class OneDriveFileSource(
    override val id: String,
    tokens: TokenProvider,
    client: OkHttpClient,
    tempDir: File,
) : CloudHttp(tokens, client, tempDir), FileSource {

    private fun enc(path: String) = PathUtils.normalize(path).trim('/').split('/').joinToString("/") {
        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }

    /** URL of the item at [path], optionally followed by "/children", "/content"... */
    private fun item(path: String, suffix: String = ""): String {
        val p = PathUtils.normalize(path)
        return if (p == "/") "$BASE/root$suffix" else "$BASE/root:/${enc(p)}:$suffix"
    }

    private fun get(url: String) = call { token -> Request.Builder().url(url).header("Authorization", "Bearer $token").get().build() }

    private fun entry(dir: String, o: JsonObject): FileEntry? {
        val name = o["name"].str() ?: return null
        val isDir = o["folder"] != null || o["package"] != null
        val modified = (o["fileSystemInfo"] as? JsonObject)?.get("lastModifiedDateTime").str() ?: o["lastModifiedDateTime"].str()
        return FileEntry(
            name = name,
            path = PathUtils.join(dir, name),
            isDirectory = isDir,
            size = if (isDir) 0 else o["size"].long() ?: 0,
            lastModified = modified?.let(HttpDates::parseIso) ?: 0L,
            childCount = (o["folder"] as? JsonObject)?.get("childCount").long()?.toInt() ?: -1,
        )
    }

    override fun list(path: String): List<FileEntry> {
        val out = mutableListOf<FileEntry>()
        var url: String? = item(path, "/children?\$top=1000")
        while (url != null) {
            val resp = get(url).jsonOrThrow("OneDrive list")
            resp["value"]?.jsonArray?.forEach { v -> entry(path, v.jsonObject)?.let { out += it } }
            url = resp["@odata.nextLink"].str()
        }
        return out
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        val resp = get(item(p))
        if (resp.code == 404) {
            resp.close()
            return null
        }
        val e = entry(PathUtils.parent(p) ?: "/", resp.jsonOrThrow("OneDrive stat")) ?: return null
        return if (p == "/") e.copy(name = "/", path = "/", isDirectory = true) else e.copy(path = p)
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val resp = call { token ->
            Request.Builder().url(item(path, "/content")).header("Authorization", "Bearer $token")
                .apply { if (offset > 0) header("Range", "bytes=$offset-") }
                .get().build()
        }
        if (!resp.isSuccessful) resp.checkOk("OneDrive download")
        val body = resp.body!!.byteStream()
        if (offset > 0 && resp.code == 200) StreamUtils.skipFully(body, offset)
        return body
    }

    override fun openOutput(path: String): OutputStream = bufferedUpload { upload(path, it) }

    private fun upload(path: String, file: File) {
        if (file.length() <= SIMPLE_LIMIT) {
            call { token ->
                Request.Builder().url(item(path, "/content")).header("Authorization", "Bearer $token")
                    .put(file.asRequestBody(OCTET)).build()
            }.checkOk("OneDrive upload")
            return
        }
        val session = call { token ->
            Request.Builder().url(item(path, "/createUploadSession")).header("Authorization", "Bearer $token")
                .post("{\"item\":{\"@microsoft.graph.conflictBehavior\":\"replace\"}}".toRequestBody(JSON)).build()
        }.jsonOrThrow("OneDrive upload")
        val uploadUrl = session["uploadUrl"].str() ?: throw FileSourceException("OneDrive: no upload URL")
        val total = file.length()
        RandomAccessFile(file, "r").use { raf ->
            var offset = 0L
            val buf = ByteArray(CHUNK)
            while (offset < total) {
                val n = minOf(CHUNK.toLong(), total - offset).toInt()
                raf.seek(offset)
                raf.readFully(buf, 0, n)
                val bytes = buf.copyOf(n)
                val req = Request.Builder().url(uploadUrl)
                    .header("Content-Range", "bytes $offset-${offset + n - 1}/$total")
                    .put(bytes.toRequestBody(OCTET)).build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw FileSourceException("OneDrive upload: HTTP ${r.code}")
                }
                offset += n
            }
        }
    }

    override fun createDirectory(path: String): FileEntry {
        val parent = PathUtils.parent(path) ?: "/"
        val body = buildJsonObject {
            put("name", PathUtils.name(path))
            put("folder", buildJsonObject { })
            put("@microsoft.graph.conflictBehavior", "fail")
        }
        call { token ->
            Request.Builder().url(item(parent, "/children")).header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(JSON)).build()
        }.jsonOrThrow("OneDrive mkdir")
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), true, 0, System.currentTimeMillis())
    }

    override fun createFile(path: String): FileEntry {
        openOutput(path).close()
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), false, 0, System.currentTimeMillis())
    }

    override fun delete(path: String) {
        val resp = call { token -> Request.Builder().url(item(path)).header("Authorization", "Bearer $token").delete().build() }
        if (resp.code == 404) resp.close() else resp.checkOk("OneDrive delete")
    }

    private fun patch(path: String, newParent: String?, newName: String) {
        val body = buildJsonObject {
            put("name", newName)
            if (newParent != null) {
                val p = PathUtils.normalize(newParent)
                put("parentReference", buildJsonObject { put("path", if (p == "/") "/drive/root:" else "/drive/root:$p") })
            }
        }
        call { token ->
            Request.Builder().url(item(path)).header("Authorization", "Bearer $token")
                .patch(body.toString().toRequestBody(JSON)).build()
        }.jsonOrThrow("OneDrive move")
    }

    override fun rename(path: String, newName: String): FileEntry {
        patch(path, null, newName)
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        return stat(target) ?: throw FileSourceException("OneDrive: rename failed")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        patch(from, toDirectory, newName); true
    }.getOrDefault(false)

    override fun setLastModified(path: String, time: Long): Boolean = runCatching {
        val body = "{\"fileSystemInfo\":{\"lastModifiedDateTime\":\"${HttpDates.formatIso(time)}\"}}"
        call { token ->
            Request.Builder().url(item(path)).header("Authorization", "Bearer $token").patch(body.toRequestBody(JSON)).build()
        }.checkOk("OneDrive touch")
        true
    }.getOrDefault(false)

    fun accountInfo(): CloudAccountInfo {
        val me = get("https://graph.microsoft.com/v1.0/me").jsonOrThrow("OneDrive account")
        val drive = runCatching { get(BASE).jsonOrThrow("OneDrive drive") }.getOrNull()
        val quota = (drive?.get("quota") as? JsonObject)?.let { CloudQuota(it["used"].long() ?: 0, it["total"].long() ?: 0) }
        return CloudAccountInfo(me["displayName"].str() ?: "OneDrive", me["userPrincipalName"].str() ?: me["mail"].str() ?: "", quota)
    }

    companion object {
        private const val BASE = "https://graph.microsoft.com/v1.0/me/drive"
        private val JSON = "application/json".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val SIMPLE_LIMIT = 4L * 1024 * 1024
        private const val CHUNK = 320 * 1024 * 16 // 5 MiB, multiple of 320 KiB as required
    }
}
