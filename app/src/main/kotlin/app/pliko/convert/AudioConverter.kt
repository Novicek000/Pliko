package app.pliko.convert

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder

/**
 * Audio (or the sound of a video) → WAV / M4A (AAC) / FLAC / OPUS / MP3.
 * Decodes with Android's MediaCodec to 16-bit PCM, then encodes with MediaCodec or LAME (MP3).
 */
object AudioConverter {
    class NoAudioException : IOException("No audio track")

    fun convert(input: File, output: File, target: ConvertTarget, bitrateKbps: Int, isActive: () -> Boolean, onProgress: (Float?) -> Unit) {
        val ex = MediaExtractor()
        var sink: PcmSink? = null
        var dec: MediaCodec? = null
        try {
            ex.setDataSource(input.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw NoAudioException()
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            dec = codec
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var shorts = ShortArray(0)
            while (true) {
                if (!isActive()) throw kotlinx.coroutines.CancellationException()
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val count = if (float) info.size / 4 else info.size / 2
                    if (shorts.size < count) shorts = ShortArray(count)
                    if (float) {
                        val fb = buf.asFloatBuffer()
                        for (k in 0 until count) shorts[k] = (fb.get(k).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    } else {
                        buf.asShortBuffer().get(shorts, 0, count)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (count > 0) {
                        val outCh = minOf(channels, 2)
                        val s = sink ?: createSink(output, target, rate, outCh, bitrateKbps).also { sink = it }
                        if (channels > 2) {
                            // Keep front left/right of surround sound.
                            val frames = count / channels
                            for (f in 0 until frames) { shorts[f * 2] = shorts[f * channels]; shorts[f * 2 + 1] = shorts[f * channels + 1] }
                            s.write(shorts, frames * 2)
                        } else {
                            s.write(shorts, count)
                        }
                    }
                    if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            (sink ?: throw NoAudioException()).finish()
            sink = null
            onProgress(1f)
        } catch (e: Throwable) {
            runCatching { sink?.abort() }
            output.delete()
            throw e
        } finally {
            runCatching { dec?.stop() }
            runCatching { dec?.release() }
            ex.release()
        }
    }

    private fun createSink(output: File, target: ConvertTarget, rate: Int, channels: Int, bitrateKbps: Int): PcmSink = when (target) {
        ConvertTarget.WAV -> WavSink(output, rate, channels)
        ConvertTarget.MP3 -> Mp3Sink(output, rate, channels, bitrateKbps)
        ConvertTarget.M4A -> {
            val aacRates = setOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000)
            val outRate = if (rate in aacRates) rate else if (rate % 11025 == 0) 44100 else 48000
            CodecSink(output, MediaFormat.MIMETYPE_AUDIO_AAC, rate, outRate, channels, bitrateKbps, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
        ConvertTarget.OPUS -> {
            if (Build.VERSION.SDK_INT < 29) throw ImageConverter.UnsupportedException("OPUS needs Android 10")
            CodecSink(output, MediaFormat.MIMETYPE_AUDIO_OPUS, rate, 48000, channels, bitrateKbps.coerceAtMost(256), MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        }
        ConvertTarget.FLAC -> CodecSink(output, MediaFormat.MIMETYPE_AUDIO_FLAC, rate, if (rate > 192_000) 48000 else rate, channels, 0, null)
        else -> error("not an audio format: $target")
    }

    /** Receives interleaved 16-bit PCM. */
    interface PcmSink {
        fun write(pcm: ShortArray, samples: Int)
        fun finish()
        fun abort()
    }

    private class WavSink(file: File, private val rate: Int, private val channels: Int) : PcmSink {
        private val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
        private var bytes = ByteArray(0)
        private var dataSize = 0L

        override fun write(pcm: ShortArray, samples: Int) {
            if (bytes.size < samples * 2) bytes = ByteArray(samples * 2)
            for (i in 0 until samples) { val v = pcm[i].toInt(); bytes[i * 2] = v.toByte(); bytes[i * 2 + 1] = (v shr 8).toByte() }
            raf.write(bytes, 0, samples * 2)
            dataSize += samples * 2L
        }

        override fun finish() {
            val h = java.nio.ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt((36 + dataSize).coerceAtMost(0xFFFFFFFFL).toInt()); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(channels.toShort()); h.putInt(rate)
            h.putInt(rate * channels * 2); h.putShort((channels * 2).toShort()); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(dataSize.coerceAtMost(0xFFFFFFFFL).toInt())
            raf.seek(0); raf.write(h.array()); raf.close()
        }

        override fun abort() = raf.close()
    }

    private class Mp3Sink(file: File, rate: Int, channels: Int, bitrateKbps: Int) : PcmSink {
        private val enc = Mp3Encoder(rate, channels, bitrateKbps)
        private val out: OutputStream = BufferedOutputStream(FileOutputStream(file), 256 * 1024)
        override fun write(pcm: ShortArray, samples: Int) = enc.encode(pcm, samples) { b, n -> out.write(b, 0, n) }
        override fun finish() {
            enc.flush { b, n -> out.write(b, 0, n) }
            enc.close(); out.close()
        }
        override fun abort() { enc.close(); out.close() }
    }

    /** AAC (in .m4a), OPUS (in .ogg/.opus) through MediaMuxer, or FLAC written as a raw .flac stream. */
    private class CodecSink(
        private val file: File,
        mime: String,
        inRate: Int,
        private val rate: Int,
        private val channels: Int,
        bitrateKbps: Int,
        muxerFormat: Int?,
    ) : PcmSink {
        private val resampler = if (inRate != rate) Resampler(inRate, rate, channels) else null
        private val enc = MediaCodec.createEncoderByType(mime)
        private val muxer = muxerFormat?.let { MediaMuxer(file.path, it) }
        private val raw: OutputStream? = if (muxer == null) BufferedOutputStream(FileOutputStream(file), 256 * 1024) else null
        private var track = -1
        private var frames = 0L
        private val info = MediaCodec.BufferInfo()
        private var wroteFlacMarker = false

        init {
            val f = MediaFormat.createAudioFormat(mime, rate, channels)
            if (bitrateKbps > 0) f.setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            if (mime == MediaFormat.MIMETYPE_AUDIO_FLAC) f.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
        }

        override fun write(pcm: ShortArray, samples: Int) {
            var data = pcm
            var len = samples
            resampler?.let { r -> data = r.process(pcm, samples); len = data.size }
            var off = 0
            while (off < len) {
                val idx = enc.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    val buf = enc.getInputBuffer(idx)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.clear()
                    var n = minOf(len - off, buf.remaining() / 2)
                    n -= n % channels
                    buf.asShortBuffer().put(data, off, n)
                    enc.queueInputBuffer(idx, 0, n * 2, frames * 1_000_000L / rate, 0)
                    frames += n / channels
                    off += n
                }
                drain(false)
            }
        }

        override fun finish() {
            while (true) {
                val idx = enc.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    enc.queueInputBuffer(idx, 0, 0, frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(false)
            }
            drain(true)
            release(stopMuxer = true)
            if (muxer == null) patchFlacTotalSamples()
        }

        /**
         * The encoder writes STREAMINFO before it knows the length (total samples = 0), so players
         * would show no duration and could not seek. Fill it in afterwards.
         */
        private fun patchFlacTotalSamples() {
            RandomAccessFile(file, "rw").use { f ->
                if (f.length() < 42) return
                val head = ByteArray(26)
                f.readFully(head)
                if (String(head, 0, 4, Charsets.US_ASCII) != "fLaC" || (head[4].toInt() and 0x7F) != 0) return
                val total = frames.coerceAtMost((1L shl 36) - 1)
                head[21] = ((head[21].toInt() and 0xF0) or ((total ushr 32).toInt() and 0x0F)).toByte()
                for (k in 0 until 4) head[22 + k] = (total ushr (24 - 8 * k)).toByte()
                f.seek(21)
                f.write(head, 21, 5)
            }
        }

        override fun abort() = release(stopMuxer = false)

        private fun release(stopMuxer: Boolean) {
            runCatching { enc.stop() }
            enc.release()
            muxer?.let { m ->
                if (stopMuxer && track >= 0) m.stop()
                runCatching { m.release() }
            }
            raw?.close()
        }

        private fun drain(endOfStream: Boolean) {
            var idle = 0
            while (true) {
                val o = enc.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                when {
                    o == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) return
                        if (++idle > 500) throw IOException("Encoder did not finish")
                    }
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> if (muxer != null) {
                        track = muxer.addTrack(enc.outputFormat)
                        muxer.start()
                    }
                    o >= 0 -> {
                        val b = enc.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (muxer != null) {
                            if (!config && info.size > 0 && track >= 0) muxer.writeSampleData(track, b, info)
                        } else if (info.size > 0) {
                            val bytes = ByteArray(info.size).also { b.get(it) }
                            // A FLAC stream starts with "fLaC" and the STREAMINFO block (the codec config).
                            if (!wroteFlacMarker) {
                                wroteFlacMarker = true
                                if (!(bytes.size >= 4 && bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() && bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte())) {
                                    raw!!.write("fLaC".toByteArray())
                                }
                            }
                            raw!!.write(bytes)
                        }
                        enc.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }
    }

    /** Linear-interpolation resampler for interleaved 16-bit PCM, streaming. */
    internal class Resampler(private val inRate: Int, private val outRate: Int, private val channels: Int) {
        private var pos = 0.0 // position of the next output frame, in input frames relative to [last]
        private val last = ShortArray(channels)
        private var hasLast = false

        fun process(pcm: ShortArray, samples: Int): ShortArray {
            val inFrames = samples / channels
            if (inFrames == 0) return ShortArray(0)
            val step = inRate.toDouble() / outRate
            // Frame -1 = [last] (end of the previous chunk), frames 0..inFrames-1 = this chunk.
            fun sample(frame: Int, ch: Int): Int = if (frame < 0) last[ch].toInt() else pcm[frame * channels + ch].toInt()
            val start = if (hasLast) -1 else 0
            val out = ShortArray(((inFrames + 2) / step + 2).toInt() * channels)
            var n = 0
            var p = if (hasLast) pos - 1 else pos
            while (p <= inFrames - 1) {
                val i0 = kotlin.math.floor(p).toInt().coerceAtLeast(start)
                val i1 = (i0 + 1).coerceAtMost(inFrames - 1)
                val t = p - i0
                for (ch in 0 until channels) {
                    val v = sample(i0, ch) + (sample(i1, ch) - sample(i0, ch)) * t
                    out[n++] = v.toInt().coerceIn(-32768, 32767).toShort()
                }
                p += step
            }
            for (ch in 0 until channels) last[ch] = pcm[(inFrames - 1) * channels + ch]
            hasLast = true
            pos = p - (inFrames - 1) // relative to the new [last]
            return out.copyOf(n)
        }
    }
}
