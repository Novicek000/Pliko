package app.pliko.core.fs

enum class FileKind { FOLDER, IMAGE, VIDEO, AUDIO, DOCUMENT, APK, ARCHIVE, TEXT, OTHER }

/** What a [FileKind.DOCUMENT] is, so that each sort can have its own icon. */
enum class DocumentKind { PDF, TEXT, SHEET, SLIDES, BOOK }

object FileTypes {
    private val image = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "dng", "svg",
        "tif", "tiff", "tga", "psd", "ico", "jfif", "jp2", "qoi", "pcx", "cr2", "nef", "arw", "orf", "rw2", "raf")
    private val video = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv",
        "mpg", "mpeg", "vob", "ogv", "asf", "rm", "rmvb", "m2ts", "mts", "divx", "f4v", "3g2", "mxf")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "wma", "mid", "midi",
        "ape", "wv", "mka", "ac3", "dts", "aiff", "aif", "m4b", "mpc", "tta", "dsf", "dff", "oga", "mp2", "caf", "au")
    private val documentKinds: Map<String, DocumentKind> = mapOf(
        DocumentKind.PDF to listOf("pdf"),
        DocumentKind.TEXT to listOf("doc", "docx", "docm", "dot", "dotx", "odt", "rtf", "pages"),
        DocumentKind.SHEET to listOf("xls", "xlsx", "xlsm", "xlsb", "xltx", "ods", "csv", "numbers"),
        DocumentKind.SLIDES to listOf("ppt", "pptx", "pptm", "pps", "ppsx", "odp", "key"),
        DocumentKind.BOOK to listOf("epub", "mobi", "azw3", "fb2"),
    ).flatMap { (kind, extensions) -> extensions.map { it to kind } }.toMap()
    private val document = documentKinds.keys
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

    /** The sort of document behind [ext], null when it isn't a document. */
    fun documentKind(ext: String): DocumentKind? = documentKinds[ext.lowercase()]

    val documentExtensions: Set<String> get() = document + setOf("txt", "md")
    val archiveExtensions: Set<String> get() = archive
}
