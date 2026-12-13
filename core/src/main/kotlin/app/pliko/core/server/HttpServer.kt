package app.pliko.core.server

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class HttpRequest(
    val method: String,
    /** Decoded path without query, e.g. "/api/list". */
    val path: String,
    /** Raw (still encoded) path, useful for building links. */
    val rawPath: String,
    val query: Map<String, String>,
    /** Header names are lower-case. */
    val headers: Map<String, String>,
    val body: InputStream,
    val remoteAddress: InetAddress?,
) {
    fun header(name: String): String? = headers[name.lowercase()]
    val contentLength: Long get() = header("content-length")?.toLongOrNull() ?: -1
    val cookies: Map<String, String>
        get() = header("cookie")?.split(';')?.mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i).trim() to it.substring(i + 1).trim()
        }?.toMap() ?: emptyMap()

    fun readBodyBytes(limit: Int = 16 * 1024 * 1024): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = body.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IOException("Request body too large")
        }
        return out.toByteArray()
    }

    fun readBodyText(): String = String(readBodyBytes(), Charsets.UTF_8)
}

class HttpResponse(
    val status: Int,
    val headers: MutableMap<String, String> = linkedMapOf(),
    val body: InputStream? = null,
    /** Body length, or -1 to send chunked. */
    val length: Long = 0,
) {
    fun header(name: String, value: String) = apply { headers[name] = value }

    companion object {
        fun bytes(status: Int, data: ByteArray, contentType: String) = HttpResponse(
            status, linkedMapOf("Content-Type" to contentType), data.inputStream(), data.size.toLong(),
        )

        fun text(status: Int, text: String, contentType: String = "text/plain; charset=utf-8") =
            bytes(status, text.toByteArray(Charsets.UTF_8), contentType)

        fun html(text: String, status: Int = 200) = text(status, text, "text/html; charset=utf-8")
        fun json(text: String, status: Int = 200) = text(status, text, "application/json; charset=utf-8")
        fun empty(status: Int) = HttpResponse(status)
    }
}

fun interface HttpHandler {
    fun handle(request: HttpRequest): HttpResponse
}

/**
 * Small HTTP/1.1 server (keep-alive, chunked bodies, 100-continue). Used for Web Access,
 * the WebDAV server, local media streaming and OAuth redirects.
 */
class HttpServer(
    private val port: Int,
    private val bindAddress: InetAddress? = null,
    private val handler: HttpHandler,
    private val maxThreads: Int = 32,
) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = ThreadPoolExecutor(0, maxThreads, 30, TimeUnit.SECONDS, SynchronousQueue()) { r ->
        Thread(r, "pliko-http").apply { isDaemon = true }
    }
    private val sockets = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())

    val actualPort: Int get() = serverSocket?.localPort ?: port
    val isRunning: Boolean get() = serverSocket?.isClosed == false

    @Synchronized
    fun start() {
        if (isRunning) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(bindAddress, port), 64)
        serverSocket = ss
        acceptThread = Thread({
            while (!ss.isClosed) {
                val socket = try {
                    ss.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    pool.execute { serve(socket) }
                } catch (e: Exception) {
                    runCatching { socket.close() }
                }
            }
        }, "pliko-http-accept").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private fun serve(socket: Socket) {
        sockets += socket
        try {
            socket.soTimeout = 60_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            while (!socket.isClosed) {
                val requestLine = readLine(input) ?: break
                if (requestLine.isEmpty()) continue
                val parts = requestLine.split(' ')
                if (parts.size < 3) {
                    writeSimple(output, 400, close = true)
                    break
                }
                val (method, target, version) = parts
                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) break
                    val i = line.indexOf(':')
                    if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                    if (headers.size > 100) return
                }
                val keepAlive = when {
                    headers["connection"]?.equals("close", true) == true -> false
                    version == "HTTP/1.0" -> headers["connection"]?.equals("keep-alive", true) == true
                    else -> true
                }
                if (headers["expect"]?.equals("100-continue", true) == true) {
                    output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    output.flush()
                }
                val body: InputStream = when {
                    headers["transfer-encoding"]?.contains("chunked", true) == true -> ChunkedInputStream(input)
                    else -> LimitedInputStream(input, headers["content-length"]?.toLongOrNull() ?: 0L)
                }
                val rawPath = target.substringBefore('?').let { if (it.startsWith("http://") || it.startsWith("https://")) "/" + it.substringAfter("://").substringAfter('/', "") else it }
                val path = decodePath(rawPath)
                val query = parseQuery(target.substringAfter('?', ""))
                val request = HttpRequest(method.uppercase(), path, rawPath, query, headers, body, socket.inetAddress)
                val response = try {
                    handler.handle(request)
                } catch (e: Exception) {
                    HttpResponse.text(500, "Error: ${e.message}")
                }
                // Drain what the handler did not read so the connection stays usable.
                val drained = drain(body, 1L shl 20)
                val close = !keepAlive || !drained
                writeResponse(output, response, method.equals("HEAD", true), close)
                if (close) break
            }
        } catch (_: SocketTimeoutException) {
        } catch (_: SocketException) {
        } catch (_: IOException) {
        } catch (_: Exception) {
            // A file source failing halfway through a body (for example an SMB share that was
            // closed) only ends this connection; the player asks again with a Range request.
        } finally {
            sockets -= socket
            runCatching { socket.close() }
        }
    }

    private fun drain(body: InputStream, max: Long): Boolean {
        var total = 0L
        val buf = ByteArray(8192)
        return try {
            while (true) {
                val n = body.read(buf)
                if (n < 0) return true
                total += n
                if (total > max) return false
            }
            @Suppress("UNREACHABLE_CODE")
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun writeSimple(out: OutputStream, status: Int, close: Boolean) {
        writeResponse(out, HttpResponse.text(status, statusText(status)), false, close)
    }

    private fun writeResponse(out: OutputStream, response: HttpResponse, head: Boolean, close: Boolean) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(response.status).append(' ').append(statusText(response.status)).append("\r\n")
        val headers = LinkedHashMap(response.headers)
        headers.putIfAbsent("Server", "Pliko")
        headers.putIfAbsent("Date", app.pliko.core.net.HttpDates.format(System.currentTimeMillis()))
        val chunked = response.body != null && response.length < 0
        if (chunked) headers["Transfer-Encoding"] = "chunked"
        else if (!headers.containsKey("Content-Length")) headers["Content-Length"] = (if (response.body == null) 0 else response.length).toString()
        headers["Connection"] = if (close) "close" else "keep-alive"
        headers.forEach { (k, v) -> sb.append(k).append(": ").append(v.replace("\r", "").replace("\n", "")).append("\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        val body = response.body
        try {
            if (body != null && !head) {
                val buf = ByteArray(64 * 1024)
                if (chunked) {
                    while (true) {
                        val n = body.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(Integer.toHexString(n).toByteArray())
                        out.write(CRLF)
                        out.write(buf, 0, n)
                        out.write(CRLF)
                    }
                    out.write("0\r\n\r\n".toByteArray())
                } else {
                    var left = response.length
                    while (left > 0) {
                        val n = body.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
            }
        } finally {
            runCatching { body?.close() }
        }
        out.flush()
    }

    companion object {
        private val CRLF = "\r\n".toByteArray()

        fun decodePath(raw: String): String = try {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (e: Exception) {
            raw
        }

        fun parseQuery(q: String): Map<String, String> {
            if (q.isEmpty()) return emptyMap()
            return q.split('&').filter { it.isNotEmpty() }.associate {
                val k = it.substringBefore('=')
                val v = it.substringAfter('=', "")
                runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k) to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            }
        }

        /** Percent-encodes each path segment (keeps '/'). */
        fun encodePath(path: String): String = path.split('/').joinToString("/") { seg ->
            java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }

        internal fun readLine(input: InputStream): String? {
            val sb = ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0) return if (sb.size() == 0) null else sb.toString(Charsets.ISO_8859_1.name())
                if (c == '\n'.code) break
                if (c != '\r'.code) sb.write(c)
                if (sb.size() > 16 * 1024) throw IOException("Header line too long")
            }
            // Header bytes are ISO-8859-1 on the wire, but browsers put UTF-8 in paths.
            return String(sb.toByteArray(), Charsets.UTF_8)
        }

        fun statusText(code: Int): String = when (code) {
            200 -> "OK"; 201 -> "Created"; 204 -> "No Content"; 206 -> "Partial Content"; 207 -> "Multi-Status"
            301 -> "Moved Permanently"; 302 -> "Found"; 304 -> "Not Modified"
            400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 409 -> "Conflict"; 412 -> "Precondition Failed"; 416 -> "Range Not Satisfiable"
            423 -> "Locked"; 500 -> "Internal Server Error"; 501 -> "Not Implemented"; 507 -> "Insufficient Storage"
            else -> "Status"
        }
    }
}

internal class LimitedInputStream(private val input: InputStream, private var left: Long) : InputStream() {
    override fun read(): Int {
        if (left <= 0) return -1
        val c = input.read()
        if (c >= 0) left--
        return c
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val n = input.read(b, off, minOf(len.toLong(), left).toInt())
        if (n < 0) {
            left = 0
            return -1
        }
        left -= n
        return n
    }

    override fun available(): Int = minOf(input.available().toLong(), left).toInt()
    override fun close() {}
}

internal class ChunkedInputStream(private val input: InputStream) : InputStream() {
    private var remaining = 0L
    private var eof = false

    private fun nextChunk() {
        if (remaining == 0L && !eof) {
            var line = HttpServer.readLine(input) ?: throw IOException("Truncated chunk")
            if (line.isEmpty()) line = HttpServer.readLine(input) ?: throw IOException("Truncated chunk")
            remaining = line.substringBefore(';').trim().toLong(16)
            if (remaining == 0L) {
                eof = true
                // trailers
                while (true) {
                    val t = HttpServer.readLine(input) ?: break
                    if (t.isEmpty()) break
                }
            }
        }
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (eof) return -1
        nextChunk()
        if (eof) return -1
        val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) throw IOException("Truncated chunk")
        remaining -= n
        if (remaining == 0L) {
            // consume CRLF after chunk data
            HttpServer.readLine(input)
        }
        return n
    }

    override fun close() {}
}
