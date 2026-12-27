package app.pliko.core.archive

import org.tukaani.xz.LZMA2Options

/**
 * Memory for packing 7z and TAR.XZ. One packer at the usual level takes about 95 MB, and an app on Android gets
 * as little as 192 MB: two at once would close the app. So they share what there is, and one that starts while
 * another runs may pack with a smaller dictionary (a slightly bigger file).
 */
internal object LzmaMemory {
    private var taken = 0L

    fun <T> use(limit: Long = Runtime.getRuntime().maxMemory() / 5 * 3, block: (LZMA2Options) -> T): T {
        val options: LZMA2Options
        val size: Long
        synchronized(this) {
            options = (LZMA2Options.PRESET_DEFAULT downTo 1).asSequence().map { LZMA2Options(it) }
                .firstOrNull { taken + it.bytes <= limit } ?: LZMA2Options(0)
            size = options.bytes
            taken += size
        }
        try {
            return block(options)
        } finally {
            synchronized(this) { taken -= size }
        }
    }

    private val LZMA2Options.bytes get() = encoderMemoryUsage * 1024L
}
