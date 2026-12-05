package app.pliko.core.fs

enum class FileKind { FOLDER, IMAGE, VIDEO, AUDIO, DOCUMENT, APK, ARCHIVE, TEXT, OTHER }

object FileTypes {
    private val image = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "dng", "svg")
    private val video = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "wma", "mid", "midi")
    private val document = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "epub", "csv", "pages", "numbers", "key")
    private val archive = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "lzma", "cpio", "arj", "txz", "tbz2", "cab")
    private val text = setOf("txt", "md", "log", "json", "xml", "html", "htm", "css", "js", "kt", "java", "py", "sh", "ini", "conf", "cfg", "prop", "properties", "yml", "yaml", "toml", "c", "h", "cpp")

    fun kindOf(entry: FileEntry): FileKind = if (entry.isDirectory) FileKind.FOLDER else kindOfExtension(entry.extension)

    fun kindOfExtension(ext: String): FileKind = when (ext.lowercase()) {
        in image -> FileKind.IMAGE
        in video -> FileKind.VIDEO
        in audio -> FileKind.AUDIO
        in document -> FileKind.DOCUMENT
        "apk", "apks", "xapk" -> FileKind.APK
        in archive -> FileKind.ARCHIVE
        in text -> FileKind.TEXT
        else -> FileKind.OTHER
    }

    val documentExtensions: Set<String> get() = document + setOf("txt", "md")
    val archiveExtensions: Set<String> get() = archive
}
