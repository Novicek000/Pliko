package app.pliko.media

/** What the built-in viewers handle. Extensions cover what Android plays itself plus what FFmpeg converts on the fly. */
enum class MediaKind {
    IMAGE, VIDEO, AUDIO;

    companion object {
        private val images = setOf(
            "jpg", "jpeg", "jpe", "jfif", "png", "gif", "webp", "bmp", "dib", "heic", "heif", "avif", "svg", "ico", "cur", "wbmp",
            "dng", "cr2", "nef", "arw", "orf", "rw2", "raf", "srw", "pef",
            "tif", "tiff", "tga", "psd", "pcx", "sgi", "rgb", "ras", "sun", "qoi", "dds", "jp2", "j2k", "xwd", "xbm",
            "pbm", "pgm", "ppm", "pnm", "pam", "hdr", "exr",
        )
        private val videos = setOf(
            "mp4", "m4v", "mkv", "webm", "avi", "mov", "qt", "3gp", "3g2", "ts", "mts", "m2ts", "m2t", "flv", "f4v", "wmv", "asf",
            "mpg", "mpeg", "mpe", "m1v", "m2v", "vob", "ogv", "divx", "xvid", "rm", "rmvb", "dv", "mxf", "nut", "ivf", "wtv", "vc1",
        )
        private val audio = setOf(
            "mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus", "wav", "wave", "wma", "amr", "awb", "mka", "ape", "wv", "mpc",
            "tta", "ac3", "eac3", "ec3", "dts", "dtshd", "thd", "mlp", "aiff", "aif", "aifc", "au", "snd", "caf", "dsf", "dff",
            "voc", "ra", "mp2", "mp1", "mpa", "alac", "tak", "shn", "gsm", "mmf", "xwma", "w64",
        )

        fun of(name: String): MediaKind? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                in images -> IMAGE
                in videos -> VIDEO
                in audio -> AUDIO
                else -> null
            }
        }

        /** FFmpeg decoder for image formats Android cannot open itself (input "-c:v"). */
        fun ffmpegImageCodec(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
            "tif", "tiff" -> "tiff"
            "tga" -> "targa"
            "psd" -> "psd"
            "pcx" -> "pcx"
            "sgi", "rgb" -> "sgi"
            "ras", "sun" -> "sunrast"
            "qoi" -> "qoi"
            "dds" -> "dds"
            "jp2", "j2k" -> "jpeg2000"
            "xwd" -> "xwd"
            "xbm" -> "xbm"
            "pbm" -> "pbm"
            "pgm" -> "pgm"
            "ppm", "pnm" -> "ppm"
            "pam" -> "pam"
            "hdr" -> "hdr"
            "exr" -> "exr"
            else -> null
        }
    }
}
