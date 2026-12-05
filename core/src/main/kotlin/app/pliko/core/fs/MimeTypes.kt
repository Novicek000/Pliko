package app.pliko.core.fs

object MimeTypes {
    private val map = mapOf(
        "txt" to "text/plain; charset=utf-8", "log" to "text/plain; charset=utf-8", "md" to "text/markdown; charset=utf-8",
        "html" to "text/html; charset=utf-8", "htm" to "text/html; charset=utf-8", "css" to "text/css",
        "js" to "text/javascript", "json" to "application/json", "xml" to "application/xml", "csv" to "text/csv",
        "pdf" to "application/pdf", "zip" to "application/zip", "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar", "gz" to "application/gzip", "tgz" to "application/gzip", "tar" to "application/x-tar",
        "bz2" to "application/x-bzip2", "xz" to "application/x-xz", "iso" to "application/x-iso9660-image",
        "apk" to "application/vnd.android.package-archive",
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp", "svg" to "image/svg+xml", "avif" to "image/avif",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "avi" to "video/x-msvideo",
        "mov" to "video/quicktime", "3gp" to "video/3gpp", "ts" to "video/mp2t", "flv" to "video/x-flv", "wmv" to "video/x-ms-wmv",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac", "ogg" to "audio/ogg",
        "opus" to "audio/opus", "wav" to "audio/wav", "wma" to "audio/x-ms-wma", "amr" to "audio/amr",
        "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text", "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "epub" to "application/epub+zip", "srt" to "application/x-subrip", "vtt" to "text/vtt",
    )

    fun forExtension(ext: String): String = map[ext.lowercase()] ?: "application/octet-stream"
    fun forName(name: String): String = forExtension(name.substringAfterLast('.', ""))
    fun isMedia(name: String): Boolean = forName(name).let { it.startsWith("video/") || it.startsWith("audio/") }
}
