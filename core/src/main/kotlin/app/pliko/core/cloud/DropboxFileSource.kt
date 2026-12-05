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

class DropboxFileSource(
    override val id: String,
    tokens: TokenProvider,
    client: OkHttpClient,
    tempDir: File,
) : CloudHttp(tokens, client, tempDir), FileSource {

    private fun dbx(path: String): String = PathUtils.normalize(path).let { if (it == "/") "" else it }

    private fun rpc(endpoint: String, body: JsonObject?): okhttp3.Response = call { token ->
        Request.Builder().url("https://api.dropboxapi.com/2/$endpoint")
            .header("Authorization", "Bearer $token")
            .post((body?.toString() ?: "null").toRequestBody(JSON))
            .build()
    }

    private fun entry(o: JsonObject): FileEntry? {
        val tag = o[".tag"].str() ?: return null
        if (tag == "deleted") return null
        val dir = tag == "folder"
        val name = o["name"].str() ?: return null
        val display = o["path_display"].str() ?: ("/" + name)
        return FileEntry(
            name = name,
            path = PathUtils.normalize(display),
            isDirectory = dir,
            size = if (dir) 0 else o["size"].long() ?: 0,
            lastModified = o["client_modified"].str()?.let(HttpDates::parseIso) ?: o["server_modified"].str()?.let(HttpDates::parseIso) ?: 0L,
        )
    }

    override fun list(path: String): List<FileEntry> {
        val out = mutableListOf<FileEntry>()
        var resp = rpc("files/list_folder", buildJsonObject { put("path", dbx(path)); put("limit", 2000) }).jsonOrThrow("Dropbox list")
        while (true) {
            resp["entries"]?.jsonArray?.forEach { e -> entry(e.jsonObject)?.let { out += it.copy(path = PathUtils.join(path, it.name)) } }
            if (resp["has_more"]?.toString() != "true") break
            val cursor = resp["cursor"].str() ?: break
            resp = rpc("files/list_folder/continue", buildJsonObject { put("cursor", cursor) }).jsonOrThrow("Dropbox list")
        }
        return out
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        if (p == "/") return FileEntry("/", "/", true, 0, 0)
        val resp = rpc("files/get_metadata", buildJsonObject { put("path", dbx(p)) })
        if (resp.code == 409) {
            resp.close()
            return null
        }
        return entry(resp.jsonOrThrow("Dropbox stat"))?.copy(path = p)
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val resp = call { token ->
            Request.Builder().url("https://content.dropboxapi.com/2/files/download")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", headerJson(buildJsonObject { put("path", dbx(path)) }))
                .apply { if (offset > 0) header("Range", "bytes=$offset-") }
                .post(ByteArray(0).toRequestBody(null))
                .build()
        }
        if (!resp.isSuccessful) resp.checkOk("Dropbox download")
        val body = resp.body!!.byteStream()
        if (offset > 0 && resp.code == 200) StreamUtils.skipFully(body, offset)
        return body
    }

    override fun openOutput(path: String): OutputStream = bufferedUpload { file -> upload(path, file) }

    private fun upload(path: String, file: File) {
        val commit = buildJsonObject {
            put("path", dbx(path))
            put("mode", "overwrite")
            put("mute", true)
        }
        if (file.length() <= SIMPLE_LIMIT) {
            call { token ->
                Request.Builder().url("https://content.dropboxapi.com/2/files/upload")
                    .header("Authorization", "Bearer $token")
                    .header("Dropbox-API-Arg", headerJson(commit))
                    .post(file.asRequestBody(OCTET))
                    .build()
            }.checkOk("Dropbox upload")
            return
        }
        // Upload session for big files.
        val start = call { token ->
            Request.Builder().url("https://content.dropboxapi.com/2/files/upload_session/start")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", "{\"close\":false}")
                .post(ByteArray(0).toRequestBody(OCTET))
                .build()
        }.jsonOrThrow("Dropbox upload")
        val session = start["session_id"].str() ?: throw FileSourceException("Dropbox: no session")
        var offset = 0L
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(CHUNK)
            while (offset < file.length()) {
                val n = minOf(CHUNK.toLong(), file.length() - offset).toInt()
                raf.seek(offset)
                raf.readFully(buf, 0, n)
                val arg = "{\"cursor\":{\"session_id\":\"$session\",\"offset\":$offset},\"close\":false}"
                val bytes = buf.copyOf(n)
                call { token ->
                    Request.Builder().url("https://content.dropboxapi.com/2/files/upload_session/append_v2")
                        .header("Authorization", "Bearer $token")
                        .header("Dropbox-API-Arg", arg)
                        .post(bytes.toRequestBody(OCTET))
                        .build()
                }.checkOk("Dropbox upload")
                offset += n
            }
        }
        val finish = buildJsonObject {
            put("cursor", buildJsonObject { put("session_id", session); put("offset", offset) })
            put("commit", commit)
        }
        call { token ->
            Request.Builder().url("https://content.dropboxapi.com/2/files/upload_session/finish")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", headerJson(finish))
                .post(ByteArray(0).toRequestBody(OCTET))
                .build()
        }.checkOk("Dropbox upload")
    }

    override fun createDirectory(path: String): FileEntry {
        rpc("files/create_folder_v2", buildJsonObject { put("path", dbx(path)); put("autorename", false) }).jsonOrThrow("Dropbox mkdir")
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), true, 0, System.currentTimeMillis())
    }

    override fun createFile(path: String): FileEntry {
        openOutput(path).close()
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), false, 0, System.currentTimeMillis())
    }

    override fun delete(path: String) {
        val resp = rpc("files/delete_v2", buildJsonObject { put("path", dbx(path)) })
        if (resp.code == 409) resp.close() else resp.checkOk("Dropbox delete")
    }

    private fun move(from: String, to: String) {
        rpc("files/move_v2", buildJsonObject {
            put("from_path", dbx(from)); put("to_path", dbx(to)); put("autorename", false)
        }).jsonOrThrow("Dropbox move")
    }

    override fun rename(path: String, newName: String): FileEntry {
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        move(path, target)
        return stat(target) ?: throw FileSourceException("Dropbox: rename failed")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        move(from, PathUtils.join(toDirectory, newName)); true
    }.getOrDefault(false)

    fun accountInfo(): CloudAccountInfo {
        val acc = rpc("users/get_current_account", null).jsonOrThrow("Dropbox account")
        val usage = runCatching { rpc("users/get_space_usage", null).jsonOrThrow("Dropbox usage") }.getOrNull()
        val quota = usage?.let {
            val used = it["used"].long() ?: 0
            val total = it["allocation"]?.jsonObject?.get("allocated").long() ?: 0
            CloudQuota(used, total)
        }
        return CloudAccountInfo(
            name = acc["name"]?.jsonObject?.get("display_name").str() ?: "Dropbox",
            email = acc["email"].str() ?: "",
            quota = quota,
        )
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val SIMPLE_LIMIT = 140L * 1024 * 1024
        private const val CHUNK = 8 * 1024 * 1024

        /** Dropbox-API-Arg must be ASCII: escape everything else as \uXXXX. */
        fun headerJson(obj: JsonObject): String = buildString {
            for (c in obj.toString()) if (c.code < 128) append(c) else append("\\u%04x".format(c.code))
        }
    }
}
