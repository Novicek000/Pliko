package app.pliko

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** A GitHub with one release, v99.0.0, whose APK is [apk]. */
class FakeReleases(private val apk: File) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"
    @Volatile var downloads = 0
        private set
    private val worker = thread {
        while (!socket.isClosed) runCatching {
            socket.accept().use { s ->
                val lines = s.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.takeIf(String::isNotEmpty) }.toList() }
                val out = s.getOutputStream()
                fun head(length: Long) = out.write("HTTP/1.1 200 OK\r\nContent-Length: $length\r\nConnection: close\r\n\r\n".toByteArray())
                if (lines.first().split(' ')[1].endsWith(".apk")) {
                    downloads++
                    head(apk.length())
                    apk.inputStream().use { it.copyTo(out) }
                } else {
                    val body = """[{"tag_name":"v99.0.0","assets":[{"name":"Pliko-99.0.0.apk","browser_download_url":"$url/Pliko-99.0.0.apk","size":${apk.length()}}]}]"""
                    head(body.length.toLong())
                    out.write(body.toByteArray())
                }
                out.flush()
            }
        }
    }

    override fun close() {
        socket.close()
        worker.join(2_000)
    }
}
