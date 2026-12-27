package app.pliko.core.cloud

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import app.pliko.core.net.HttpDates
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Google Drive v3. Drive is id based, so paths are resolved folder by folder and cached.
 * Google Docs/Sheets/Slides appear as .docx/.xlsx/.pptx exports (read-only).
 */
class GoogleDriveFileSource(
    override val id: String,
    tokens: TokenProvider,
    client: OkHttpClient,
    tempDir: File,
) : CloudHttp(tokens, client, tempDir), FileSource {

    private class Node(val id: String, val entry: FileEntry, val mime: String)

    private val cache = ConcurrentHashMap<String, Node>()

    private fun get(url: okhttp3.HttpUrl) = call { t -> Request.Builder().url(url).header("Authorization", "Bearer $t").get().build() }

    private fun q(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    private fun toNode(dir: String, o: JsonObject): Node? {
        val id = o["id"].str() ?: return null
        val mime = o["mimeType"].str() ?: ""
        var name = o["name"].str() ?: return null
        val isDir = mime == FOLDER
        if (mime.startsWith("application/vnd.google-apps.") && !isDir) {
            val export = EXPORTS[mime] ?: return null
            name = "$name.${export.second}"
        }
        val entry = FileEntry(
            name = name,
            path = PathUtils.join(dir, name),
            isDirectory = isDir,
            size = if (isDir) 0 else o["size"].long() ?: 0,
            lastModified = o["modifiedTime"].str()?.let(HttpDates::parseIso) ?: 0L,
        )
        return Node(id, entry, mime)
    }

    private fun listNodes(dir: String, folderId: String): List<Node> {
        val out = mutableListOf<Node>()
        var page: String? = null
        do {
            val url = "$API/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'${q(folderId)}' in parents and trashed = false")
                .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,modifiedTime)")
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("orderBy", "folder,name")
                .apply { page?.let { addQueryParameter("pageToken", it) } }
                .build()
            val resp = get(url).jsonOrThrow("Google Drive list")
            resp["files"]?.jsonArray?.forEach { f -> toNode(dir, f.jsonObject)?.let { out += it } }
            page = resp["nextPageToken"].str()
        } while (page != null)
        // Same name twice is legal on Drive; keep the first, like most clients do.
        val seen = HashSet<String>()
        return out.filter { seen.add(it.entry.name) }.onEach { cache[it.entry.path] = it }
    }

    private fun node(path: String): Node? {
        val p = PathUtils.normalize(path)
        if (p == "/") return Node("root", FileEntry("/", "/", true, 0, 0), FOLDER)
        cache[p]?.let { return it }
        val parent = node(PathUtils.parent(p) ?: "/") ?: return null
        if (!parent.entry.isDirectory) return null
        return listNodes(PathUtils.parent(p) ?: "/", parent.id).firstOrNull { it.entry.name == PathUtils.name(p) }
    }

    private fun requireNode(path: String) = node(path) ?: throw FileSourceException("Google Drive: not found: $path")

    override fun list(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        val n = requireNode(p)
        // Drop cached children so renames done elsewhere show up.
        cache.keys.removeIf { PathUtils.parent(it) == p }
        return listNodes(p, n.id).map { it.entry }
    }

    override fun stat(path: String): FileEntry? = node(path)?.entry

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val n = requireNode(path)
        val export = EXPORTS[n.mime]
        val url = if (export != null) {
            "$API/files/${n.id}/export".toHttpUrl().newBuilder().addQueryParameter("mimeType", export.first).build()
        } else {
            "$API/files/${n.id}".toHttpUrl().newBuilder().addQueryParameter("alt", "media").build()
        }
        val resp = call { t ->
            Request.Builder().url(url).header("Authorization", "Bearer $t")
                .apply { if (offset > 0 && export == null) header("Range", "bytes=$offset-") }
                .get().build()
        }
        if (!resp.isSuccessful) resp.checkOk("Google Drive download")
        val body = resp.body!!.byteStream()
        if (offset > 0 && resp.code == 200) StreamUtils.skipFully(body, offset)
        return body
    }

    override fun openOutput(path: String): OutputStream = bufferedUpload { upload(path, it) }

    private fun upload(path: String, file: File) {
        val p = PathUtils.normalize(path)
        val existing = node(p)?.takeIf { !it.entry.isDirectory && !EXPORTS.containsKey(it.mime) }
        val parent = requireNode(PathUtils.parent(p) ?: "/")
        val start = if (existing != null) {
            call { t ->
                Request.Builder().url("$UPLOAD/files/${existing.id}?uploadType=resumable").header("Authorization", "Bearer $t")
                    .patch("{}".toRequestBody(JSON)).build()
            }
        } else {
            val meta = buildJsonObject {
                put("name", PathUtils.name(p))
                put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parent.id)) })
            }
            call { t ->
                Request.Builder().url("$UPLOAD/files?uploadType=resumable").header("Authorization", "Bearer $t")
                    .post(meta.toString().toRequestBody(JSON)).build()
            }
        }
        val location = start.use { r ->
            if (!r.isSuccessful) throw FileSourceException("Google Drive upload: HTTP ${r.code} ${r.body?.string()?.take(200)}")
            r.header("Location") ?: throw FileSourceException("Google Drive upload: no session")
        }
        http.newCall(Request.Builder().url(location).put(file.asRequestBody(OCTET)).build()).execute().use { r ->
            if (!r.isSuccessful) throw FileSourceException("Google Drive upload: HTTP ${r.code}")
            val o = OAuth.json.parseToJsonElement(r.body!!.string()).jsonObject
            cache.remove(p)
            o["id"].str()?.let { id -> cache[p] = Node(id, FileEntry(PathUtils.name(p), p, false, file.length(), System.currentTimeMillis()), o["mimeType"].str() ?: "") }
        }
    }

    override fun createDirectory(path: String): FileEntry {
        val p = PathUtils.normalize(path)
        val parent = requireNode(PathUtils.parent(p) ?: "/")
        val meta = buildJsonObject {
            put("name", PathUtils.name(p))
            put("mimeType", FOLDER)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parent.id)) })
        }
        val o = call { t ->
            Request.Builder().url("$API/files?fields=id,name,mimeType,modifiedTime").header("Authorization", "Bearer $t")
                .post(meta.toString().toRequestBody(JSON)).build()
        }.jsonOrThrow("Google Drive mkdir")
        val n = toNode(PathUtils.parent(p) ?: "/", o) ?: throw FileSourceException("Google Drive: mkdir failed")
        cache[p] = n
        return n.entry
    }

    override fun createFile(path: String): FileEntry {
        openOutput(path).close()
        return stat(path) ?: throw FileSourceException("Google Drive: create failed")
    }

    override fun delete(path: String) {
        val n = node(path) ?: return
        // For good, like in the other clouds, and not to Drive's own trash, where it would still take up space.
        val gone = call { t -> Request.Builder().url("$API/files/${n.id}").header("Authorization", "Bearer $t").delete().build() }
        if (gone.code == 403) {
            // A file shared by someone else, which only its owner may destroy.
            gone.close()
            call { t ->
                Request.Builder().url("$API/files/${n.id}").header("Authorization", "Bearer $t")
                    .patch("{\"trashed\":true}".toRequestBody(JSON)).build()
            }.checkOk("Google Drive delete")
        } else if (gone.code == 404) gone.close() else gone.checkOk("Google Drive delete")
        val p = PathUtils.normalize(path)
        cache.keys.removeIf { PathUtils.isSameOrDescendant(p, it) }
    }

    private fun patch(path: String, newName: String, newParent: String?) {
        val n = requireNode(path)
        val oldParent = requireNode(PathUtils.parent(path) ?: "/")
        val url = "$API/files/${n.id}".toHttpUrl().newBuilder().apply {
            if (newParent != null) {
                val np = requireNode(newParent)
                addQueryParameter("addParents", np.id)
                addQueryParameter("removeParents", oldParent.id)
            }
        }.build()
        val name = if (EXPORTS.containsKey(n.mime)) newName.substringBeforeLast('.') else newName
        call { t ->
            Request.Builder().url(url).header("Authorization", "Bearer $t")
                .patch(buildJsonObject { put("name", name) }.toString().toRequestBody(JSON)).build()
        }.checkOk("Google Drive move")
        val p = PathUtils.normalize(path)
        cache.keys.removeIf { PathUtils.isSameOrDescendant(p, it) }
    }

    override fun rename(path: String, newName: String): FileEntry {
        patch(path, newName, null)
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        return stat(target) ?: throw FileSourceException("Google Drive: rename failed")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        patch(from, newName, toDirectory); true
    }.getOrDefault(false)

    override fun setLastModified(path: String, time: Long): Boolean = runCatching {
        val n = requireNode(path)
        call { t ->
            Request.Builder().url("$API/files/${n.id}").header("Authorization", "Bearer $t")
                .patch("{\"modifiedTime\":\"${HttpDates.formatIso(time)}\"}".toRequestBody(JSON)).build()
        }.checkOk("Google Drive touch")
        true
    }.getOrDefault(false)

    fun accountInfo(): CloudAccountInfo {
        val o = get("$API/about?fields=user,storageQuota".toHttpUrl()).jsonOrThrow("Google Drive account")
        val user = o["user"] as? JsonObject
        val q = o["storageQuota"] as? JsonObject
        return CloudAccountInfo(
            name = user?.get("displayName").str() ?: "Google Drive",
            email = user?.get("emailAddress").str() ?: "",
            quota = q?.let { CloudQuota(it["usage"].long() ?: 0, it["limit"].long() ?: 0) },
        )
    }

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER = "application/vnd.google-apps.folder"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private val EXPORTS = mapOf(
            "application/vnd.google-apps.document" to ("application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx"),
            "application/vnd.google-apps.spreadsheet" to ("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx"),
            "application/vnd.google-apps.presentation" to ("application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx"),
            "application/vnd.google-apps.drawing" to ("image/png" to "png"),
        )
    }
}
