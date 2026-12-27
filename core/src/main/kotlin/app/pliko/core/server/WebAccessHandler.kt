package app.pliko.core.server

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileNames
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * "Web Access": a browser UI + JSON API to manage the phone's files from a computer on the same
 * network. Access needs the password shown in the app; sessions are cookies.
 */
class WebAccessHandler(
    private val source: FileSource,
    /** Label → absolute path of the locations offered in the UI (internal storage, SD card...). */
    private val roots: Map<String, String>,
    private val password: String,
    private val onEvent: (String) -> Unit = {},
    /** Moves a path to the phone's trash ("Ostatnio usunięte"); null or false = delete for good. */
    private val trash: ((String) -> Boolean)? = null,
    /** False for storage without a trash (USB drives): the page then warns that deleting is final. */
    private val hasTrash: (String) -> Boolean = { true },
) : HttpHandler {
    private val sessions = ConcurrentHashMap<String, Long>()
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }
    private val failedLogins = ConcurrentHashMap<String, Int>()

    private val indexHtml: ByteArray by lazy {
        WebAccessHandler::class.java.getResourceAsStream("/webaccess/index.html")!!.use { it.readBytes() }
    }

    private fun allowed(path: String): Boolean = roots.values.any { PathUtils.isSameOrDescendant(it, PathUtils.normalize(path)) }

    private fun session(req: HttpRequest): Boolean {
        val token = req.cookies["pliko"] ?: req.header("x-pliko-token") ?: return false
        val exp = sessions[token] ?: return false
        if (exp < System.currentTimeMillis()) {
            sessions.remove(token)
            return false
        }
        sessions[token] = System.currentTimeMillis() + SESSION_MS
        return true
    }

    override fun handle(request: HttpRequest): HttpResponse {
        val p = request.path
        return try {
            when {
                p == "/" || p == "/index.html" -> HttpResponse.bytes(200, indexHtml, "text/html; charset=utf-8")
                    .header("Cache-Control", "no-store")
                p == "/api/login" && request.method == "POST" -> login(request)
                p.startsWith("/api/") && !session(request) -> HttpResponse.json("{\"error\":\"auth\"}", 401)
                p == "/api/logout" -> {
                    request.cookies["pliko"]?.let { sessions.remove(it) }
                    HttpResponse.json("{}").header("Set-Cookie", "pliko=; Path=/; Max-Age=0")
                }
                p == "/api/roots" -> HttpResponse.json(buildJsonArray {
                    roots.forEach { (label, path) -> add(buildJsonObject { put("name", label); put("path", path); put("trash", trash != null && hasTrash(path)) }) }
                }.toString())
                p == "/api/list" -> list(request)
                p == "/api/file" -> file(request)
                p == "/api/upload" && request.method == "POST" -> upload(request)
                p == "/api/mkdir" && request.method == "POST" -> mkdir(request)
                p == "/api/rename" && request.method == "POST" -> rename(request)
                p == "/api/delete" && request.method == "POST" -> delete(request)
                p == "/api/config" -> HttpResponse.json(buildJsonObject { put("trash", trash != null) }.toString())
                p == "/api/zip" -> zip(request)
                p == "/api/save" && request.method == "POST" -> save(request)
                else -> HttpResponse.text(404, "Not found")
            }
        } catch (e: Exception) {
            HttpResponse.json(buildJsonObject { put("error", e.message ?: e.javaClass.simpleName) }.toString(), 500)
        }
    }

    private fun login(req: HttpRequest): HttpResponse {
        val ip = req.remoteAddress?.hostAddress ?: "?"
        if ((failedLogins[ip] ?: 0) >= 10) return HttpResponse.json("{\"error\":\"blocked\"}", 429)
        val body = json.parseToJsonElement(req.readBodyText().ifBlank { "{}" }).jsonObject
        val given = body["password"]?.jsonPrimitive?.content ?: ""
        if (!WebDavHandler.constantEquals(given.trim(), password)) {
            failedLogins.merge(ip, 1, Int::plus)
            Thread.sleep(400)
            return HttpResponse.json("{\"error\":\"password\"}", 403)
        }
        failedLogins.remove(ip)
        val token = ByteArray(24).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        sessions[token] = System.currentTimeMillis() + SESSION_MS
        onEvent("login:$ip")
        return HttpResponse.json("{\"ok\":true}").header("Set-Cookie", "pliko=$token; Path=/; HttpOnly; SameSite=Strict")
    }

    private fun entryJson(e: FileEntry) = buildJsonObject {
        put("name", e.name)
        put("path", e.path)
        put("dir", e.isDirectory)
        put("size", e.size)
        put("mtime", e.lastModified)
        put("hidden", e.isHidden)
    }

    private fun list(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.query["path"] ?: roots.values.first())
        if (!allowed(path)) return HttpResponse.json("{\"error\":\"forbidden\"}", 403)
        val entries = source.list(path).sortedWith(compareBy<FileEntry>({ !it.isDirectory }, { it.name.lowercase() }))
        return HttpResponse.json(buildJsonObject {
            put("path", path)
            put("entries", JsonArray(entries.map(::entryJson)))
        }.toString())
    }

    private fun file(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.query["path"] ?: return HttpResponse.text(400, "path"))
        if (!allowed(path)) return HttpResponse.text(403, "Forbidden")
        val e = source.stat(path) ?: return HttpResponse.text(404, "Not found")
        if (e.isDirectory) return HttpResponse.text(400, "Folder")
        return FileResponses.serve(source, e, req, download = req.query["download"] == "1")
    }

    private fun upload(req: HttpRequest): HttpResponse {
        val dir = PathUtils.normalize(req.query["dir"] ?: return HttpResponse.text(400, "dir"))
        val rawName = req.query["name"] ?: return HttpResponse.text(400, "name")
        // Keep folder structure from drag & drop of folders ("a/b/c.txt").
        val rel = PathUtils.normalize(rawName).trim('/')
        if (rel.isEmpty() || rel.split('/').any { FileNames.validate(it) != null }) return HttpResponse.json("{\"error\":\"name\"}", 400)
        if (!allowed(dir)) return HttpResponse.text(403, "Forbidden")
        var parent = dir
        rel.split('/').dropLast(1).forEach { seg ->
            parent = PathUtils.join(parent, seg)
            if (source.stat(parent) == null) source.createDirectory(parent)
        }
        val leaf = rel.substringAfterLast('/')
        val name = if (req.query["overwrite"] == "1") leaf else FileNames.uniqueName(leaf, false) { source.exists(PathUtils.join(parent, it)) }
        val target = PathUtils.join(parent, name)
        try {
            source.openOutput(target).use { out -> req.body.copyTo(out, 128 * 1024) }
        } catch (e: Exception) {
            runCatching { source.delete(target) }
            throw e
        }
        onEvent("upload:$name")
        return HttpResponse.json(entryJson(source.stat(target)!!).toString())
    }

    private fun bodyObj(req: HttpRequest) = json.parseToJsonElement(req.readBodyText()).jsonObject

    private fun mkdir(req: HttpRequest): HttpResponse {
        val b = bodyObj(req)
        val dir = PathUtils.normalize(b["dir"]!!.jsonPrimitive.content)
        val name = b["name"]!!.jsonPrimitive.content.trim()
        if (FileNames.validate(name) != null || !allowed(dir)) return HttpResponse.json("{\"error\":\"name\"}", 400)
        if (source.exists(PathUtils.join(dir, name))) return HttpResponse.json("{\"error\":\"exists\"}", 409)
        return HttpResponse.json(entryJson(source.createDirectory(PathUtils.join(dir, name))).toString())
    }

    private fun rename(req: HttpRequest): HttpResponse {
        val b = bodyObj(req)
        val path = PathUtils.normalize(b["path"]!!.jsonPrimitive.content)
        val name = b["name"]!!.jsonPrimitive.content.trim()
        if (FileNames.validate(name) != null || !allowed(path) || roots.values.any { PathUtils.normalize(it) == path }) {
            return HttpResponse.json("{\"error\":\"name\"}", 400)
        }
        if (name != PathUtils.name(path) && name.lowercase() != PathUtils.name(path).lowercase() &&
            source.exists(PathUtils.join(PathUtils.parent(path) ?: "/", name))) return HttpResponse.json("{\"error\":\"exists\"}", 409)
        return HttpResponse.json(entryJson(source.rename(path, name)).toString())
    }

    private fun delete(req: HttpRequest): HttpResponse {
        val paths = bodyObj(req)["paths"]!!.jsonArray.map { PathUtils.normalize((it as JsonPrimitive).content) }
        if (paths.any { p -> !allowed(p) || roots.values.any { PathUtils.normalize(it) == p } }) return HttpResponse.json("{\"error\":\"forbidden\"}", 403)
        paths.forEach { if (trash?.invoke(it) != true) source.delete(it) }
        onEvent("delete:${paths.size}")
        return HttpResponse.json("{\"ok\":true}")
    }

    private fun save(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.query["path"] ?: return HttpResponse.text(400, "path"))
        if (!allowed(path)) return HttpResponse.text(403, "Forbidden")
        val bytes = req.readBodyBytes(32 * 1024 * 1024)
        source.openOutput(path).use { it.write(bytes) }
        return HttpResponse.json(entryJson(source.stat(path)!!).toString())
    }

    /**
     * Several files or whole folders as one ZIP, streamed while it is being packed.
     * Paths come as a JSON array in "paths" (query or form body, so a plain form POST can trigger the download).
     */
    private fun zip(req: HttpRequest): HttpResponse {
        val form = if (req.method == "POST") HttpServer.parseQuery(req.readBodyText().replace("+", "%20")) else emptyMap()
        val raw = form["paths"] ?: req.query["paths"] ?: return HttpResponse.text(400, "paths")
        val paths = json.parseToJsonElement(raw).jsonArray.map { PathUtils.normalize((it as JsonPrimitive).content) }
        if (paths.isEmpty() || paths.any { !allowed(it) }) return HttpResponse.text(403, "Forbidden")
        val entries = paths.mapNotNull { source.stat(it) }
        if (entries.isEmpty()) return HttpResponse.text(404, "Not found")
        val base = (form["name"] ?: req.query["name"])?.takeIf { it.isNotBlank() }
            ?: if (entries.size == 1) entries[0].name else PathUtils.name(PathUtils.parent(paths[0]) ?: "").ifEmpty { "pliko" }
        val fileName = FileNames.validate("$base.zip")?.let { "pliko.zip" } ?: "$base.zip"
        val pipeIn = java.io.PipedInputStream(256 * 1024)
        val pipeOut = java.io.PipedOutputStream(pipeIn)
        Thread({
            try {
                java.util.zip.ZipOutputStream(pipeOut.buffered(256 * 1024)).use { zip ->
                    fun add(e: FileEntry, prefix: String) {
                        val name = prefix + e.name
                        if (e.isDirectory) {
                            zip.putNextEntry(java.util.zip.ZipEntry("$name/").apply { time = e.lastModified })
                            zip.closeEntry()
                            runCatching { source.list(e.path) }.getOrDefault(emptyList()).forEach { add(it, "$name/") }
                        } else {
                            zip.putNextEntry(java.util.zip.ZipEntry(name).apply { time = e.lastModified })
                            runCatching { source.openInput(e.path).use { it.copyTo(zip, 64 * 1024) } }
                            zip.closeEntry()
                        }
                    }
                    entries.forEach { add(it, "") }
                }
            } catch (_: Exception) {
                runCatching { pipeOut.close() }
            }
        }, "webaccess-zip").apply { isDaemon = true }.start()
        onEvent("zip:${entries.size}")
        val encoded = java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        return HttpResponse(200, linkedMapOf("Content-Type" to "application/zip"), pipeIn, -1)
            .header("Content-Disposition", "attachment; filename=\"pliko.zip\"; filename*=UTF-8''$encoded")
            .header("Cache-Control", "no-store")
    }

    companion object {
        private const val SESSION_MS = 12L * 60 * 60 * 1000
    }
}
