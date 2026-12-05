package app.pliko.core.server

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.MimeTypes
import app.pliko.core.fs.PathUtils
import app.pliko.core.net.HttpDates
import java.util.Base64
import java.util.UUID

/**
 * WebDAV server (class 1 + fake locking) over any [FileSource]. Lets Windows/macOS/Linux map
 * the phone as a network drive. [root] is the folder exposed as "/".
 */
class WebDavHandler(
    private val source: FileSource,
    private val root: String,
    private val username: String?,
    private val password: String?,
    private val readOnly: Boolean = false,
) : HttpHandler {

    private fun real(path: String) = PathUtils.normalize(root + "/" + PathUtils.normalize(path))
    private fun virtual(realPath: String): String {
        val r = PathUtils.normalize(root)
        val p = PathUtils.normalize(realPath)
        return PathUtils.normalize(if (r == "/") p else p.removePrefix(r))
    }

    private fun authorized(req: HttpRequest): Boolean {
        if (username.isNullOrEmpty()) return true
        val h = req.header("authorization") ?: return false
        if (!h.startsWith("Basic ", ignoreCase = true)) return false
        val decoded = runCatching { String(Base64.getDecoder().decode(h.substring(6).trim()), Charsets.UTF_8) }.getOrNull() ?: return false
        val i = decoded.indexOf(':')
        if (i < 0) return false
        return constantEquals(decoded.substring(0, i), username) && constantEquals(decoded.substring(i + 1), password ?: "")
    }

    override fun handle(request: HttpRequest): HttpResponse {
        if (request.method == "OPTIONS" && !authorized(request) && request.path == "/") {
            // Some clients probe OPTIONS without credentials first.
            return options()
        }
        if (!authorized(request)) {
            return HttpResponse.text(401, "Unauthorized").header("WWW-Authenticate", "Basic realm=\"Pliko\", charset=\"UTF-8\"")
        }
        if (readOnly && request.method in WRITE_METHODS) return HttpResponse.text(403, "Read-only")
        return try {
            when (request.method) {
                "OPTIONS" -> options()
                "PROPFIND" -> propfind(request)
                "PROPPATCH" -> proppatch(request)
                "GET", "HEAD" -> get(request)
                "PUT" -> put(request)
                "MKCOL" -> mkcol(request)
                "DELETE" -> delete(request)
                "MOVE" -> moveOrCopy(request, move = true)
                "COPY" -> moveOrCopy(request, move = false)
                "LOCK" -> lock(request)
                "UNLOCK" -> HttpResponse.empty(204)
                else -> HttpResponse.text(405, "Method not allowed")
            }
        } catch (e: Exception) {
            HttpResponse.text(500, e.message ?: "Error")
        }
    }

    private fun options() = HttpResponse.empty(200)
        .header("DAV", "1, 2")
        .header("MS-Author-Via", "DAV")
        .header("Allow", "OPTIONS, GET, HEAD, PUT, DELETE, PROPFIND, PROPPATCH, MKCOL, COPY, MOVE, LOCK, UNLOCK")

    private fun stat(virtualPath: String): FileEntry? {
        val r = real(virtualPath)
        if (r == PathUtils.normalize(root)) return source.stat(r)?.copy(isDirectory = true) ?: FileEntry("/", r, true, 0, 0)
        return source.stat(r)
    }

    private fun href(virtualPath: String, isDir: Boolean): String {
        val p = HttpServer.encodePath(PathUtils.normalize(virtualPath))
        return if (isDir && !p.endsWith("/")) "$p/" else p
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun responseXml(sb: StringBuilder, virtualPath: String, e: FileEntry) {
        sb.append("<d:response><d:href>").append(xmlEscape(href(virtualPath, e.isDirectory))).append("</d:href>")
        sb.append("<d:propstat><d:prop>")
        sb.append("<d:displayname>").append(xmlEscape(if (virtualPath == "/") "Pliko" else PathUtils.name(virtualPath))).append("</d:displayname>")
        if (e.isDirectory) {
            sb.append("<d:resourcetype><d:collection/></d:resourcetype>")
        } else {
            sb.append("<d:resourcetype/>")
            sb.append("<d:getcontentlength>").append(e.size).append("</d:getcontentlength>")
            sb.append("<d:getcontenttype>").append(xmlEscape(MimeTypes.forName(e.name))).append("</d:getcontenttype>")
            sb.append("<d:getetag>\"").append(e.lastModified.toString(16)).append('-').append(e.size.toString(16)).append("\"</d:getetag>")
        }
        val modified = if (e.lastModified > 0) e.lastModified else System.currentTimeMillis()
        sb.append("<d:getlastmodified>").append(HttpDates.format(modified)).append("</d:getlastmodified>")
        sb.append("<d:creationdate>").append(HttpDates.formatIso(modified)).append("</d:creationdate>")
        sb.append("<d:supportedlock><d:lockentry><d:lockscope><d:exclusive/></d:lockscope><d:locktype><d:write/></d:locktype></d:lockentry></d:supportedlock>")
        if (e.isHidden) sb.append("<d:ishidden>1</d:ishidden>")
        sb.append("</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>")
    }

    private fun propfind(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        val entry = stat(path) ?: return HttpResponse.text(404, "Not found")
        val depth = req.header("depth") ?: "1"
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\">")
        responseXml(sb, path, entry)
        if (entry.isDirectory && depth != "0") {
            runCatching { source.list(real(path)) }.getOrDefault(emptyList()).forEach { child ->
                responseXml(sb, PathUtils.join(path, child.name), child)
            }
        }
        sb.append("</d:multistatus>")
        return HttpResponse.text(207, sb.toString(), "application/xml; charset=utf-8")
    }

    private fun proppatch(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        val e = stat(path) ?: return HttpResponse.text(404, "Not found")
        val body = runCatching { req.readBodyText() }.getOrDefault("")
        // Accept Windows' timestamp updates where possible.
        Regex("<[^>]*Win32LastModifiedTime[^>]*>([^<]+)<").find(body)?.groupValues?.get(1)?.let {
            val t = HttpDates.parse(it.trim())
            if (t > 0) runCatching { source.setLastModified(real(path), t) }
        }
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>")
        sb.append(xmlEscape(href(path, e.isDirectory))).append("</d:href><d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>")
        return HttpResponse.text(207, sb.toString(), "application/xml; charset=utf-8")
    }

    private fun get(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        val e = stat(path) ?: return HttpResponse.text(404, "Not found")
        if (e.isDirectory) {
            val items = runCatching { source.list(real(path)) }.getOrDefault(emptyList()).sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            val html = buildString {
                append("<!doctype html><meta charset=utf-8><title>Pliko</title><h3>").append(xmlEscape(path)).append("</h3><ul>")
                if (path != "/") append("<li><a href=\"../\">..</a></li>")
                items.forEach { append("<li><a href=\"").append(xmlEscape(href(PathUtils.join(path, it.name), it.isDirectory))).append("\">").append(xmlEscape(it.name)).append(if (it.isDirectory) "/" else "").append("</a></li>") }
                append("</ul>")
            }
            return HttpResponse.html(html)
        }
        return FileResponses.serve(source, e.copy(path = real(path)), req)
    }

    private fun put(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        if (path == "/") return HttpResponse.text(405, "Cannot PUT root")
        val parent = stat(PathUtils.parent(path) ?: "/")
        if (parent == null || !parent.isDirectory) return HttpResponse.text(409, "Parent missing")
        val existed = stat(path) != null
        source.openOutput(real(path)).use { out -> req.body.copyTo(out, 64 * 1024) }
        return HttpResponse.empty(if (existed) 204 else 201)
    }

    private fun mkcol(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        if (stat(path) != null) return HttpResponse.text(405, "Exists")
        val parent = stat(PathUtils.parent(path) ?: "/")
        if (parent == null || !parent.isDirectory) return HttpResponse.text(409, "Parent missing")
        source.createDirectory(real(path))
        return HttpResponse.empty(201)
    }

    private fun delete(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        if (path == "/") return HttpResponse.text(403, "Cannot delete root")
        stat(path) ?: return HttpResponse.text(404, "Not found")
        source.delete(real(path))
        return HttpResponse.empty(204)
    }

    private fun moveOrCopy(req: HttpRequest, move: Boolean): HttpResponse {
        val from = PathUtils.normalize(req.path)
        val e = stat(from) ?: return HttpResponse.text(404, "Not found")
        val destHeader = req.header("destination") ?: return HttpResponse.text(400, "No destination")
        val destRaw = destHeader.substringAfter("://").let { if (destHeader.contains("://")) "/" + it.substringAfter('/', "") else destHeader }
        val to = PathUtils.normalize(HttpServer.decodePath(destRaw.substringBefore('?')))
        if (to == from) return HttpResponse.text(403, "Same path")
        if (e.isDirectory && PathUtils.isSameOrDescendant(from, to)) return HttpResponse.text(409, "Into itself")
        val overwrite = req.header("overwrite")?.equals("F", true) != true
        val existing = stat(to)
        if (existing != null && !overwrite) return HttpResponse.text(412, "Exists")
        val parent = stat(PathUtils.parent(to) ?: "/")
        if (parent == null || !parent.isDirectory) return HttpResponse.text(409, "Parent missing")
        if (existing != null) source.delete(real(to))
        val toParent = real(PathUtils.parent(to) ?: "/")
        val name = PathUtils.name(to)
        if (move && source.moveWithin(real(from), toParent, name)) {
            return HttpResponse.empty(if (existing != null) 204 else 201)
        }
        copyRecursive(e.copy(path = real(from)), real(to))
        if (move) source.delete(real(from))
        return HttpResponse.empty(if (existing != null) 204 else 201)
    }

    private fun copyRecursive(e: FileEntry, target: String) {
        if (e.isDirectory) {
            source.createDirectory(target)
            source.list(e.path).forEach { copyRecursive(it, PathUtils.join(target, it.name)) }
        } else {
            source.openInput(e.path).use { input -> source.openOutput(target).use { input.copyTo(it, 64 * 1024) } }
        }
    }

    private fun lock(req: HttpRequest): HttpResponse {
        val path = PathUtils.normalize(req.path)
        runCatching { req.readBodyText() }
        val created = if (stat(path) == null && path != "/") {
            // LOCK on an unmapped URL creates an empty file (RFC 4918 7.3).
            runCatching { source.createFile(real(path)) }.isSuccess
        } else false
        val token = "opaquelocktoken:" + UUID.randomUUID()
        val xml = """<?xml version="1.0" encoding="utf-8"?><d:prop xmlns:d="DAV:"><d:lockdiscovery><d:activelock>""" +
            "<d:locktype><d:write/></d:locktype><d:lockscope><d:exclusive/></d:lockscope><d:depth>infinity</d:depth>" +
            "<d:owner/><d:timeout>Second-3600</d:timeout><d:locktoken><d:href>$token</d:href></d:locktoken>" +
            "<d:lockroot><d:href>${xmlEscape(href(path, false))}</d:href></d:lockroot></d:activelock></d:lockdiscovery></d:prop>"
        return HttpResponse.text(if (created) 201 else 200, xml, "application/xml; charset=utf-8").header("Lock-Token", "<$token>")
    }

    companion object {
        private val WRITE_METHODS = setOf("PUT", "MKCOL", "DELETE", "MOVE", "COPY", "PROPPATCH", "LOCK")

        fun constantEquals(a: String, b: String): Boolean =
            java.security.MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }
}
