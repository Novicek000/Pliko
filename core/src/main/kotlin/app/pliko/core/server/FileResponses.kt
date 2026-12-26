package app.pliko.core.server

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.MimeTypes
import app.pliko.core.net.HttpDates

object FileResponses {
    /** Serves a file with Range support (needed for video seeking and resumable downloads). */
    fun serve(source: FileSource, entry: FileEntry, request: HttpRequest, download: Boolean = false): HttpResponse {
        val size = entry.size
        val type = MimeTypes.forName(entry.name)
        val etag = "\"${entry.lastModified.toString(16)}-${size.toString(16)}\""
        val common = linkedMapOf(
            "Content-Type" to type,
            "Accept-Ranges" to "bytes",
            "Last-Modified" to HttpDates.format(entry.lastModified),
            "ETag" to etag,
        )
        if (download) common["Content-Disposition"] = contentDisposition(entry.name)
        if (request.header("if-none-match") == etag) return HttpResponse(304, common)

        if (size < 0) {
            // Unknown size (a file inside a bz2...): sent in chunks, without ranges.
            common.remove("Accept-Ranges")
            val body = if (request.method == "HEAD") null else source.openInput(entry.path)
            return HttpResponse(200, common, body, if (body == null) 0 else -1)
        }

        val range = request.header("range")?.let { parseRange(it, size) }
        if (range == RANGE_INVALID) {
            return HttpResponse(416, linkedMapOf("Content-Range" to "bytes */$size"))
        }
        if (range != null) {
            val (start, end) = range
            val length = end - start + 1
            val input = if (request.method == "HEAD") null else app.pliko.core.fs.StreamUtils.limit(source.openInput(entry.path, start), length).let { limited ->
                app.pliko.core.fs.StreamUtils.onClose(limited) {}
            }
            common["Content-Range"] = "bytes $start-$end/$size"
            common["Content-Length"] = length.toString()
            return HttpResponse(206, common, input ?: java.io.ByteArrayInputStream(ByteArray(0)), if (input == null) 0 else length)
        }
        common["Content-Length"] = size.toString()
        val input = if (request.method == "HEAD") null else source.openInput(entry.path)
        return HttpResponse(200, common, input, if (input == null) 0 else size)
    }

    fun contentDisposition(name: String): String {
        val ascii = name.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
        val encoded = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }

    private val RANGE_INVALID = -1L to -1L

    /** Parses a single "bytes=a-b" range. Returns null for no/unsupported range. */
    fun parseRange(header: String, size: Long): Pair<Long, Long>? {
        if (!header.startsWith("bytes=")) return null
        val spec = header.removePrefix("bytes=").split(',').first().trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val a = spec.substring(0, dash).trim()
        val b = spec.substring(dash + 1).trim()
        val range = when {
            a.isEmpty() && b.isNotEmpty() -> {
                val n = b.toLongOrNull() ?: return null
                (size - n).coerceAtLeast(0) to size - 1
            }
            a.isNotEmpty() -> {
                val start = a.toLongOrNull() ?: return null
                val end = if (b.isEmpty()) size - 1 else (b.toLongOrNull() ?: return null).coerceAtMost(size - 1)
                start to end
            }
            else -> return null
        }
        if (range.first >= size || range.first > range.second || size == 0L) return RANGE_INVALID
        return range
    }
}
