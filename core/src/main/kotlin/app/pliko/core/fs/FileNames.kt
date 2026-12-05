package app.pliko.core.fs

object FileNames {
    /** Characters that Android's FAT/exFAT/SD storage and the original app refuse. */
    const val ILLEGAL_CHARS = "/\\:*?\"<>|"
    const val MAX_LENGTH = 255

    enum class Problem { EMPTY, ILLEGAL_CHAR, TOO_LONG, DOT_ONLY }

    fun validate(name: String): Problem? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> Problem.EMPTY
            trimmed == "." || trimmed == ".." -> Problem.DOT_ONLY
            trimmed.any { it in ILLEGAL_CHARS || it.code < 32 } -> Problem.ILLEGAL_CHAR
            trimmed.toByteArray(Charsets.UTF_8).size > MAX_LENGTH -> Problem.TOO_LONG
            else -> null
        }
    }

    /**
     * Returns a name not in [taken], in the style "photo (1).jpg", "photo (2).jpg", ...
     * Folders never split an extension.
     */
    fun uniqueName(name: String, isDirectory: Boolean, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val (base, ext) = if (!isDirectory && dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        val cleanBase = Regex("""^(.*) \((\d+)\)$""").matchEntire(base)?.groupValues?.get(1) ?: base
        var i = 1
        while (true) {
            val candidate = "$cleanBase ($i)$ext"
            if (!taken(candidate)) return candidate
            i++
        }
    }
}
