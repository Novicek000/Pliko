package app.pliko.convert

/** What kind of file a conversion starts from. */
enum class ConvertKind { IMAGE, AUDIO, VIDEO, PDF, TEXT, OFFICE }

/** A format files can be converted to. */
enum class ConvertTarget(val extension: String, val label: String) {
    JPG("jpg", "JPG"),
    PNG("png", "PNG"),
    WEBP("webp", "WEBP"),
    BMP("bmp", "BMP"),
    HEIC("heic", "HEIC"),
    /** All chosen images (or a text file) as one PDF. */
    PDF("pdf", "PDF"),
    WAV("wav", "WAV"),
    M4A("m4a", "M4A"),
    FLAC("flac", "FLAC"),
    OPUS("opus", "OPUS"),
    MP3("mp3", "MP3"),
    MP4("mp4", "MP4"),
    MKV("mkv", "MKV"),
    MOV("mov", "MOV"),
    WEBM("webm", "WEBM"),
    AVI("avi", "AVI"),
    GP3("3gp", "3GP"),
    FLV("flv", "FLV"),
    WMV("wmv", "WMV"),
    MPG("mpg", "MPG"),
    OGV("ogv", "OGV"),
    GIF("gif", "GIF"),
    /** PDF → Word: the text of every page, editable. */
    DOCX("docx", "Word (DOCX)"),
    /** PDF → PowerPoint: every page as a slide picture. */
    PPTX("pptx", "PowerPoint (PPTX)"),
    ;

    val isImage get() = this in IMAGE_TARGETS
    val isAudio get() = this in AUDIO_TARGETS
    val isVideo get() = this in VIDEO_TARGETS
    /** Containers that take the phone's H.265 encoder as well as H.264. */
    val hasHevc get() = this == MP4 || this == MKV || this == MOV
    /** Quality slider (images) or bitrate choice (audio). */
    val hasQuality get() = this == JPG || this == WEBP || this == HEIC
    val hasBitrate get() = this == M4A || this == OPUS || this == MP3

    companion object {
        val IMAGE_TARGETS = listOf(JPG, PNG, WEBP, BMP, HEIC)
        val AUDIO_TARGETS = listOf(MP3, M4A, WAV, FLAC, OPUS)
        val VIDEO_TARGETS = listOf(MP4, MKV, MOV, WEBM, AVI, GP3, FLV, WMV, MPG, OGV, GIF)
    }
}

/** User choices in the convert dialog. */
data class ConvertOptions(
    /** JPG / WEBP / HEIC quality, 1..100. */
    val quality: Int = 90,
    /** MP3 / M4A / OPUS bitrate in kbit/s. */
    val bitrateKbps: Int = 192,
    /** MP4 target height in pixels; 0 keeps the original size. */
    val videoHeight: Int = 0,
    /** MP4 / MKV / MOV: H.265 instead of H.264 (smaller, not every player has it). */
    val hevc: Boolean = false,
    /** GIF: how many seconds from the start. */
    val gifSeconds: Int = 10,
)

object ConvertFormats {
    private val IMAGE = setOf("jpg", "jpeg", "jpe", "png", "webp", "heic", "heif", "avif", "gif", "bmp")
    private val AUDIO = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "amr", "awb", "3ga", "mka", "wma")
    private val VIDEO = setOf(
        "mp4", "m4v", "mkv", "webm", "3gp", "3g2", "mov", "ts", "mts", "m2ts", "avi", "divx", "flv", "f4v",
        "mpg", "mpeg", "m2v", "vob", "wmv", "asf", "ogv",
    )
    private val OFFICE = setOf("docx", "xlsx", "pptx")

    fun kindOf(name: String): ConvertKind? = when (name.substringAfterLast('.', "").lowercase()) {
        in IMAGE -> ConvertKind.IMAGE
        in AUDIO -> ConvertKind.AUDIO
        in VIDEO -> ConvertKind.VIDEO
        in OFFICE -> ConvertKind.OFFICE
        "pdf" -> ConvertKind.PDF
        "txt", "text", "log", "md" -> ConvertKind.TEXT
        else -> null
    }

    /** The kind shared by all [names], or null when they differ or one cannot be converted. */
    fun commonKind(names: List<String>): ConvertKind? {
        val kinds = names.map { kindOf(it) ?: return null }.toSet()
        return kinds.singleOrNull()
    }

    fun targets(kind: ConvertKind): List<ConvertTarget> = when (kind) {
        ConvertKind.IMAGE -> ConvertTarget.IMAGE_TARGETS + ConvertTarget.PDF
        ConvertKind.AUDIO -> ConvertTarget.AUDIO_TARGETS
        ConvertKind.VIDEO -> ConvertTarget.VIDEO_TARGETS + ConvertTarget.AUDIO_TARGETS
        ConvertKind.PDF -> listOf(ConvertTarget.DOCX, ConvertTarget.PPTX, ConvertTarget.JPG, ConvertTarget.PNG)
        ConvertKind.TEXT -> listOf(ConvertTarget.PDF)
        ConvertKind.OFFICE -> listOf(ConvertTarget.PDF)
    }

    /** The format a file already has, so the dialog does not offer "JPG → JPG". */
    fun sameFormat(name: String, target: ConvertTarget): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == target.extension || (target == ConvertTarget.JPG && ext in setOf("jpeg", "jpe")) ||
            (target == ConvertTarget.HEIC && ext == "heif") || (target == ConvertTarget.MPG && ext == "mpeg")
    }

    val BITRATES = listOf(96, 128, 192, 256, 320)
    val VIDEO_HEIGHTS = listOf(0, 1080, 720, 480)
    val GIF_HEIGHTS = listOf(480, 360, 240)
    val GIF_SECONDS = listOf(5, 10, 20, 30)
}
