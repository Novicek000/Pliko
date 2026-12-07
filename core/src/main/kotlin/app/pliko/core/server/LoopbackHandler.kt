package app.pliko.core.server

import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Handler of the 127.0.0.1-only server: streams files from any source to media players
 * ("/s/<token>/<name>") and receives OAuth redirects ("/?code=...&state=...").
 */
class LoopbackHandler : HttpHandler {
    private class Stream(val source: FileSource, val path: String, val expires: Long)

    private val streams = ConcurrentHashMap<String, Stream>()
    private val oauthWaiters = ConcurrentHashMap<String, CompletableFuture<Map<String, String>>>()
    private val random = SecureRandom()

    /** Returns the path part of a URL that plays [path] from [source] for the next hours. */
    fun register(source: FileSource, path: String): String {
        val now = System.currentTimeMillis()
        streams.entries.removeIf { it.value.expires < now }
        val token = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        streams[token] = Stream(source, PathUtils.normalize(path), now + 12L * 60 * 60 * 1000)
        return "/s/$token/" + HttpServer.encodePath(PathUtils.name(path))
    }

    fun awaitOAuth(state: String): CompletableFuture<Map<String, String>> =
        CompletableFuture<Map<String, String>>().also { oauthWaiters[state] = it }

    fun cancelOAuth(state: String) {
        oauthWaiters.remove(state)?.cancel(false)
    }

    override fun handle(request: HttpRequest): HttpResponse {
        val p = request.path
        if (p.startsWith("/s/")) {
            val token = p.removePrefix("/s/").substringBefore('/')
            val s = streams[token] ?: return HttpResponse.text(404, "Expired")
            val entry = s.source.stat(s.path) ?: return HttpResponse.text(404, "Not found")
            return FileResponses.serve(s.source, entry, request)
        }
        val state = request.query["state"]
        if (state != null && (request.query.containsKey("code") || request.query.containsKey("error"))) {
            val waiter = oauthWaiters.remove(state)
            waiter?.complete(request.query)
            val ok = waiter != null && request.query.containsKey("code")
            return HttpResponse.html(OAUTH_PAGE.replace("{msg}", oauthMessage(ok)))
        }
        return HttpResponse.text(404, "Not found")
    }

    /** Text on the page shown in the browser after signing in (set by the app in its own language). */
    @Volatile
    var oauthMessage: (ok: Boolean) -> String = { ok ->
        if (ok) "Signed in. You can go back to Pliko." else "Sign-in failed. Go back to Pliko and try again."
    }

    companion object {
        private val OAUTH_PAGE = """<!doctype html><html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Pliko</title><style>body{font-family:system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:90vh;margin:0;background:#f2f2f7;color:#111}
@media(prefers-color-scheme:dark){body{background:#000;color:#eee}}div{text-align:center;padding:24px;font-size:18px}</style>
<div><p style="font-size:42px;margin:0">📁</p><p>{msg}</p></div><script>setTimeout(function(){location.href='pliko://oauth'},600)</script></html>"""
    }
}
