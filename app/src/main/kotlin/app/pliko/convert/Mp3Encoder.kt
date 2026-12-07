package app.pliko.convert

/** MP3 encoding with LAME 3.100 (native library "mp3lame", LGPL). */
class Mp3Encoder(sampleRate: Int, private val channels: Int, bitrateKbps: Int) : AutoCloseable {
    private var handle = nativeInit(sampleRate, channels, bitrateKbps, 2)
    private var out = ByteArray(16 * 1024)

    init {
        if (handle == 0L) throw java.io.IOException("MP3 encoder: unsupported $sampleRate Hz / $channels ch / $bitrateKbps kbit/s")
    }

    /** Encodes [samples] interleaved 16-bit samples; returns MP3 bytes in [sink]. */
    fun encode(pcm: ShortArray, samples: Int, sink: (ByteArray, Int) -> Unit) {
        val frames = samples / channels
        val need = frames * 5 / 4 + 7200
        if (out.size < need) out = ByteArray(need)
        val n = nativeEncode(handle, pcm, frames, out)
        if (n < 0) throw java.io.IOException("MP3 encoder error $n")
        if (n > 0) sink(out, n)
    }

    fun flush(sink: (ByteArray, Int) -> Unit) {
        if (out.size < 7200) out = ByteArray(7200)
        val n = nativeFlush(handle, out)
        if (n > 0) sink(out, n)
    }

    override fun close() {
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    companion object {
        init {
            System.loadLibrary("mp3lame")
        }

        @JvmStatic private external fun nativeInit(sampleRate: Int, channels: Int, bitrateKbps: Int, quality: Int): Long
        @JvmStatic private external fun nativeEncode(handle: Long, pcm: ShortArray, frames: Int, out: ByteArray): Int
        @JvmStatic private external fun nativeFlush(handle: Long, out: ByteArray): Int
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
