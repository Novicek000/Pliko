package app.pliko.core.net

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WebDAV client (also used for ownCloud / Nextcloud). Uploads are buffered in a temp file so
 * the server always gets a Content-Length.
 */
class WebDavFileSource(
    override val id: String,
    baseUrl: String,
    private val username: String,
    private val password: String,
    private val tempDir: File = File(System.getProperty("java.io.tmpdir") ?: "/tmp"),
    client: OkHttpClient? = null,
) : FileSource {

    constructor(config: ServerConfig, tempDir: File = File(System.getProperty("java.io.tmpdir") ?: "/tmp")) : this(
        id = config.sourceId,
        baseUrl = buildString {
            append(if (config.type == ServerType.WEBDAVS) "https://" else "http://")
            append(config.host)
            if (config.port != config.type.defaultPort) append(":").append(config.port)
            append(PathUtils.normalize(config.path))
        },
        username = if (config.anonymous) "" else config.username,
        password = if (config.anonymous) "" else config.password,
        tempDir = tempDir,
    )

    private val base: HttpUrl = baseUrl.trimEnd('/').plus("/").toHttpUrl()
    private val basePath: String = PathUtils.normalize(base.encodedPath.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") })

    private val http: OkHttpClient = (client ?: OkHttpClient()).newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun url(path: String, dirSlash: Boolean = false): HttpUrl {
        val b = base.newBuilder()
        val segments = PathUtils.normalize(path).trim('/').split('/').filter { it.isNotEmpty() }
        // base ends with "/", so its last path segment is "" and must be replaced.
        if (segments.isNotEmpty()) {
            b.removePathSegment(base.pathSegments.size - 1)
            segments.forEach { b.addPathSegment(it) }
            if (dirSlash) b.addPathSegment("")
        }
        return b.build()
    }

    private fun request(url: HttpUrl): Request.Builder {
        val r = Request.Builder().url(url)
        if (username.isNotEmpty() || password.isNotEmpty()) r.header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
        return r
    }

    private fun execute(req: Request): Response = try {
        http.newCall(req).execute()
    } catch (e: IOException) {
        throw FileSourceException("WebDAV: ${e.message}", e)
    }

    private fun check(resp: Response, what: String) {
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw FileSourceException("WebDAV $what: HTTP $code")
        }
    }

    private val propfindBody = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""

    private fun propfind(path: String, depth: Int): List<FileEntry>? {
        val req = request(url(path)).method("PROPFIND", propfindBody.toRequestBody(XML))
            .header("Depth", depth.toString()).build()
        execute(req).use { resp ->
            if (resp.code == 404) return null
            if (resp.code != 207 && !resp.isSuccessful) throw FileSourceException("WebDAV list: HTTP ${resp.code}")
            return parseMultistatus(resp.body!!.byteStream())
        }
    }

    internal fun parseMultistatus(input: InputStream): List<FileEntry> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(input)
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val out = mutableListOf<FileEntry>()
        for (i in 0 until responses.length) {
            val r = responses.item(i) as Element
            val href = r.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
            var ok = false
            var isDir = false
            var size = 0L
            var modified = 0L
            val propstats = r.getElementsByTagNameNS("DAV:", "propstat")
            for (j in 0 until propstats.length) {
                val ps = propstats.item(j) as Element
                val status = ps.getElementsByTagNameNS("DAV:", "status").item(0)?.textContent ?: ""
                if (!status.contains(" 200")) continue
                ok = true
                val rt = ps.getElementsByTagNameNS("DAV:", "resourcetype").item(0) as Element?
                if (rt != null && rt.getElementsByTagNameNS("DAV:", "collection").length > 0) isDir = true
                ps.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull()?.let { size = it }
                ps.getElementsByTagNameNS("DAV:", "getlastmodified").item(0)?.textContent?.trim()?.let { modified = HttpDates.parse(it) }
            }
            if (!ok && propstats.length > 0) continue
            val rawPath = runCatching { href.toHttpUrl().encodedPath }.getOrElse { href.substringBefore('?') }
            val decoded = PathUtils.normalize(URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8"))
            if (!PathUtils.isSameOrDescendant(basePath, decoded)) continue
            val rel = PathUtils.normalize(decoded.removePrefix(basePath))
            out += FileEntry(
                name = if (rel == "/") "/" else PathUtils.name(rel),
                path = rel,
                isDirectory = isDir,
                size = if (isDir) 0 else size,
                lastModified = modified,
            )
        }
        return out
    }

    override fun list(path: String): List<FileEntry> {
        val p = PathUtils.normalize(path)
        val all = propfind(p, 1) ?: throw FileSourceException("WebDAV: not found: $p")
        return all.filter { it.path != p }.distinctBy { it.path }
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        return propfind(p, 0)?.firstOrNull { it.path == p } ?: propfind(p, 0)?.firstOrNull()
    }

    override fun openInput(path: String): InputStream = openInput(path, 0)

    override fun openInput(path: String, offset: Long): InputStream {
        val r = request(url(path))
        if (offset > 0) r.header("Range", "bytes=$offset-")
        val resp = execute(r.get().build())
        check(resp, "download")
        val body = resp.body!!.byteStream()
        if (offset > 0 && resp.code == 200) app.pliko.core.fs.StreamUtils.skipFully(body, offset)
        return body
    }

    override fun openOutput(path: String): OutputStream {
        tempDir.mkdirs()
        val tmp = File.createTempFile("upload", ".tmp", tempDir)
        return object : FilterOutputStream(FileOutputStream(tmp)) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                try {
                    out.close()
                    upload(path, tmp.asRequestBody(OCTET))
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    fun upload(path: String, body: RequestBody) {
        execute(request(url(path)).put(body).build()).use { check(it, "upload") }
    }

    override fun createDirectory(path: String): FileEntry {
        execute(request(url(path, dirSlash = true)).method("MKCOL", null).build()).use { check(it, "mkdir") }
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), true, 0, System.currentTimeMillis())
    }

    override fun createFile(path: String): FileEntry {
        upload(path, ByteArray(0).toRequestBody(OCTET))
        return FileEntry(PathUtils.name(path), PathUtils.normalize(path), false, 0, System.currentTimeMillis())
    }

    override fun delete(path: String) {
        execute(request(url(path)).delete().build()).use { if (it.code != 404) check(it, "delete") }
    }

    private fun move(from: String, to: String, isDir: Boolean) {
        val req = request(url(from, isDir)).method("MOVE", null)
            .header("Destination", url(to, isDir).toString())
            .header("Overwrite", "F")
            .build()
        execute(req).use { check(it, "move") }
    }

    override fun rename(path: String, newName: String): FileEntry {
        val e = stat(path) ?: throw FileSourceException("WebDAV: not found")
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        move(path, target, e.isDirectory)
        return stat(target) ?: e.copy(name = newName, path = target)
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean = runCatching {
        val e = stat(from) ?: return false
        move(from, PathUtils.join(toDirectory, newName), e.isDirectory)
        true
    }.getOrDefault(false)

    companion object {
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
    }
}
