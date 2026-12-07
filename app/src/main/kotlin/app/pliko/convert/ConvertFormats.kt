package app.pliko.convert

/** What kind of file a conversion starts from. */
enum class ConvertKind { IMAGE, AUDIO, VIDEO, PDF, TEXT }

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
    ;

    val isImage get() = this in IMAGE_TARGETS
    val isAudio get() = this in AUDIO_TARGETS
    /** Quality slider (images) or bitrate choice (audio). */
    val hasQuality get() = this == JPG || this == WEBP || this == HEIC
    val hasBitrate get() = this == M4A || this == OPUS || this == MP3

    companion object {
        val IMAGE_TARGETS = listOf(JPG, PNG, WEBP, BMP, HEIC)
        val AUDIO_TARGETS = listOf(MP3, M4A, WAV, FLAC, OPUS)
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
)

object ConvertFormats {
    private val IMAGE = setOf("jpg", "jpeg", "jpe", "png", "webp", "heic", "heif", "avif", "gif", "bmp")
    private val AUDIO = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "amr", "awb", "3ga", "mka", "wma")
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "3gp", "3g2", "mov", "ts")

    fun kindOf(name: String): ConvertKind? = when (name.substringAfterLast('.', "").lowercase()) {
        in IMAGE -> ConvertKind.IMAGE
        in AUDIO -> ConvertKind.AUDIO
        in VIDEO -> ConvertKind.VIDEO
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
        ConvertKind.VIDEO -> listOf(ConvertTarget.MP4) + ConvertTarget.AUDIO_TARGETS
        ConvertKind.PDF -> listOf(ConvertTarget.JPG, ConvertTarget.PNG)
        ConvertKind.TEXT -> listOf(ConvertTarget.PDF)
    }

    /** The format a file already has, so the dialog does not offer "JPG → JPG". */
    fun sameFormat(name: String, target: ConvertTarget): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == target.extension || (target == ConvertTarget.JPG && ext in setOf("jpeg", "jpe")) ||
            (target == ConvertTarget.HEIC && ext == "heif")
    }

    val BITRATES = listOf(96, 128, 192, 256, 320)
    val VIDEO_HEIGHTS = listOf(0, 1080, 720, 480)
}
