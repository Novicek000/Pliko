package app.pliko.core.text

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Recognises text files and decodes/encodes them without losing their encoding or line endings. */
object TextFiles {
    private val extensions = setOf(
        "txt", "text", "log", "md", "markdown", "sh", "bash", "zsh", "fish", "json", "xml", "csv", "tsv",
        "ini", "conf", "cfg", "config", "properties", "prop", "yml", "yaml", "toml", "env",
        "kt", "kts", "java", "py", "js", "mjs", "cjs", "jsx", "tsx", "html", "htm", "css", "scss", "less",
        "c", "h", "cpp", "cc", "hpp", "cs", "rs", "go", "rb", "php", "lua", "pl", "swift", "dart", "sql",
        "gradle", "bat", "cmd", "ps1", "srt", "vtt", "nfo", "rc", "tex", "diff", "patch", "gitignore",
        "gitattributes", "editorconfig", "dockerfile", "makefile", "cmake", "pro", "list", "lst", "m3u", "m3u8",
        "service", "desktop", "rules", "prefs", "plist", "svg", "url", "reg", "inf", "asc",
    )
    private val names = setOf(
        "readme", "license", "licence", "makefile", "dockerfile", "changelog", "authors", "todo",
        "hosts", "fstab", "build.prop", "default.prop", "gradlew", "copying", "notice",
    )

    /** Extensions whose text reads better in a proportional font. */
    private val prose = setOf("txt", "text", "md", "markdown", "nfo", "srt", "vtt")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isText(name: String): Boolean {
        val lower = name.lowercase()
        if (lower in names) return true
        if (lower.startsWith(".") && lower.removePrefix(".").let { it.endsWith("rc") || it.endsWith("profile") || it in extensions }) return true
        val ext = extension(name)
        return ext.isNotEmpty() && ext in extensions
    }

    fun isMarkdown(name: String) = extension(name) in setOf("md", "markdown")

    fun monospace(name: String) = extension(name) !in prose

    data class Decoded(val text: String, val charset: Charset, val bom: ByteArray, val lineSeparator: String)

    private val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    /**
     * Decodes [bytes]: honours a BOM, otherwise strict UTF-8, falling back to Windows-1250
     * (Polish files written on Windows). Line endings are normalised to "\n".
     */
    fun decode(bytes: ByteArray): Decoded {
        val (charset, bom) = when {
            bytes.startsWith(utf8Bom) -> Charsets.UTF_8 to utf8Bom
            bytes.startsWith(utf16Le) -> Charsets.UTF_16LE to utf16Le
            bytes.startsWith(utf16Be) -> Charsets.UTF_16BE to utf16Be
            isUtf8(bytes) -> Charsets.UTF_8 to ByteArray(0)
            else -> (runCatching { Charset.forName("windows-1250") }.getOrNull() ?: Charsets.ISO_8859_1) to ByteArray(0)
        }
        val raw = String(bytes, bom.size, bytes.size - bom.size, charset)
        val separator = when {
            raw.contains("\r\n") -> "\r\n"
            raw.contains('\r') -> "\r"
            else -> "\n"
        }
        val text = if (separator == "\n") raw else raw.replace("\r\n", "\n").replace('\r', '\n')
        return Decoded(text, charset, bom, separator)
    }

    fun encode(text: String, like: Decoded): ByteArray {
        val body = if (like.lineSeparator == "\n") text else text.replace("\n", like.lineSeparator)
        return like.bom + body.toByteArray(like.charset)
    }

    private fun isUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        // A truncated read can cut a multi-byte character at the end: ignore up to 3 trailing bytes.
        var end = bytes.size
        for (cut in 0..3) {
            if (end - cut < 0) break
            try {
                decoder.reset().decode(ByteBuffer.wrap(bytes, 0, end - cut))
                return true
            } catch (_: CharacterCodingException) {
                if (end - cut == 0) return false
            }
        }
        return false
    }
}
