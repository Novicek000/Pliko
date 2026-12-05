package app.pliko.core.server

import app.pliko.core.fs.LocalFileSource
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

class WebAccessTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun loginListUploadRangeDelete() {
        val root = tmp.newFolder("sdcard")
        File(root, "a.txt").writeText("hello world")
        val server = HttpServer(0, InetAddress.getLoopbackAddress(), WebAccessHandler(LocalFileSource(), mapOf("Pamięć" to root.path), "123456"))
        server.start()
        val base = "http://127.0.0.1:${server.actualPort}"
        val http = OkHttpClient()
        try {
            val json = "application/json".toMediaType()
            assertEquals(401, http.newCall(Request.Builder().url("$base/api/list").build()).execute().use { it.code })
            assertEquals(403, http.newCall(Request.Builder().url("$base/api/login").post("{\"password\":\"0\"}".toRequestBody(json)).build()).execute().use { it.code })
            val cookie = http.newCall(Request.Builder().url("$base/api/login").post("{\"password\":\"123456\"}".toRequestBody(json)).build()).execute().use {
                assertEquals(200, it.code)
                it.header("Set-Cookie")!!.substringBefore(';')
            }
            fun get(u: String, range: String? = null) = http.newCall(Request.Builder().url(base + u).header("Cookie", cookie).apply { range?.let { header("Range", it) } }.build()).execute()
            val list = get("/api/list?path=" + java.net.URLEncoder.encode(root.path, "UTF-8")).use { it.body!!.string() }
            assertTrue(list, list.contains("\"a.txt\""))
            assertEquals(403, get("/api/list?path=/etc").use { it.code })
            get("/api/file?path=" + java.net.URLEncoder.encode(File(root, "a.txt").path, "UTF-8"), "bytes=6-").use {
                assertEquals(206, it.code)
                assertEquals("world", it.body!!.string())
            }
            val up = http.newCall(Request.Builder().url("$base/api/upload?dir=" + java.net.URLEncoder.encode(root.path, "UTF-8") + "&name=" + java.net.URLEncoder.encode("folder/ż.bin", "UTF-8"))
                .header("Cookie", cookie).post(ByteArray(100_000) { 7 }.toRequestBody(null)).build()).execute().use { it.code }
            assertEquals(200, up)
            assertEquals(100_000L, File(root, "folder/ż.bin").length())
            val del = http.newCall(Request.Builder().url("$base/api/delete").header("Cookie", cookie)
                .post("{\"paths\":[\"${File(root, "folder").path}\"]}".toRequestBody(json)).build()).execute().use { it.code }
            assertEquals(200, del)
            assertTrue(!File(root, "folder").exists())
            assertEquals(200, get("/").use { it.code })
        } finally {
            server.stop()
        }
    }

    @Test fun zipDownloadAndDeleteToTrash() {
        val root = tmp.newFolder("phone")
        File(root, "a.txt").writeText("aaa")
        File(root, "docs/inner").mkdirs()
        File(root, "docs/inner/b.txt").writeText("bbbb")
        val trashed = mutableListOf<String>()
        val handler = WebAccessHandler(LocalFileSource(), mapOf("Pamięć" to root.path), "123456", trash = { trashed += it; File(it).deleteRecursively() })
        val server = HttpServer(0, InetAddress.getLoopbackAddress(), handler)
        server.start()
        val base = "http://127.0.0.1:${server.actualPort}"
        val http = OkHttpClient()
        try {
            val json = "application/json".toMediaType()
            val cookie = http.newCall(Request.Builder().url("$base/api/login").post("{\"password\":\"123456\"}".toRequestBody(json)).build()).execute().use {
                it.header("Set-Cookie")!!.substringBefore(';')
            }
            val paths = "[\"${File(root, "a.txt").path}\",\"${File(root, "docs").path}\"]"
            val form = "paths=" + java.net.URLEncoder.encode(paths, "UTF-8") + "&name=" + java.net.URLEncoder.encode("moje pliki", "UTF-8")
            val names = mutableMapOf<String, String>()
            http.newCall(Request.Builder().url("$base/api/zip").header("Cookie", cookie)
                .post(form.toRequestBody("application/x-www-form-urlencoded".toMediaType())).build()).execute().use { r ->
                assertEquals(200, r.code)
                assertTrue(r.header("Content-Disposition")!!.contains("moje%20pliki.zip"))
                java.util.zip.ZipInputStream(r.body!!.byteStream()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        names[e.name] = if (e.isDirectory) "" else z.readBytes().decodeToString()
                    }
                }
            }
            assertEquals("aaa", names["a.txt"])
            assertEquals("bbbb", names["docs/inner/b.txt"])
            assertTrue(names.containsKey("docs/"))
            assertEquals(403, http.newCall(Request.Builder().url("$base/api/zip?paths=" + java.net.URLEncoder.encode("[\"/etc\"]", "UTF-8")).header("Cookie", cookie).build()).execute().use { it.code })
            val del = http.newCall(Request.Builder().url("$base/api/delete").header("Cookie", cookie)
                .post("{\"paths\":[\"${File(root, "a.txt").path}\"]}".toRequestBody(json)).build()).execute().use { it.code }
            assertEquals(200, del)
            assertEquals(listOf(File(root, "a.txt").path), trashed)
        } finally {
            server.stop()
        }
    }

    @Test fun chunkedUploadToWebDav() {
        val root = tmp.newFolder("dav")
        val server = HttpServer(0, InetAddress.getLoopbackAddress(), WebDavHandler(LocalFileSource(), root.path, null, null))
        server.start()
        try {
            val body = object : okhttp3.RequestBody() {
                override fun contentType() = null
                override fun contentLength() = -1L // forces chunked transfer encoding
                override fun writeTo(sink: okio.BufferedSink) { repeat(50) { sink.write(ByteArray(10_000) { 1 }) } }
            }
            val code = OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1:${server.actualPort}/x.bin").put(body).build()).execute().use { it.code }
            assertEquals(201, code)
            assertEquals(500_000L, File(root, "x.bin").length())
        } finally {
            server.stop()
        }
    }
}
