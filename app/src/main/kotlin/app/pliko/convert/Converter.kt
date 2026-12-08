package app.pliko.convert

import android.content.Context
import app.pliko.core.fs.FileNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.File

/** Runs a conversion of several files to one [ConvertTarget]. */
object Converter {
    class Input(val file: File, val name: String)

    class Result(val created: List<File>, val failed: List<Pair<String, String>>)

    /**
     * Converts [inputs] into [outDir]. Output names never overwrite anything: [taken] also reports
     * names that exist in the real target folder when [outDir] is only a temporary folder.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun run(
        context: Context,
        inputs: List<Input>,
        target: ConvertTarget,
        options: ConvertOptions,
        outDir: File,
        taken: (String) -> Boolean,
        onProgress: (name: String, fraction: Float?) -> Unit,
    ): Result {
        val ctx = currentCoroutineContext()
        val active = { ctx.isActive }
        val created = mutableListOf<File>()
        val failed = mutableListOf<Pair<String, String>>()
        val used = mutableSetOf<String>()
        fun freeName(name: String, dir: Boolean = false): String =
            FileNames.uniqueName(name, dir) { it.lowercase() in used || File(outDir, it).exists() || taken(it) }.also { used += it.lowercase() }
        fun base(name: String) = name.substringBeforeLast('.').ifEmpty { name }
        val kind = ConvertFormats.kindOf(inputs.first().name)

        // Several images → one PDF.
        if (kind == ConvertKind.IMAGE && target == ConvertTarget.PDF) {
            val out = File(outDir, freeName(base(inputs.first().name) + ".pdf"))
            try {
                ImageConverter.toPdf(inputs.map { it.file }, out) { done ->
                    if (!active()) throw CancellationException()
                    onProgress(inputs.getOrNull(done)?.name ?: out.name, done.toFloat() / inputs.size)
                }
                created += out
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed += inputs.first().name to (e.message ?: e.javaClass.simpleName)
            }
            return Result(created, failed)
        }

        inputs.forEachIndexed { i, input ->
            if (!active()) throw CancellationException()
            val report = { f: Float? -> onProgress(input.name, ((i + (f ?: 0f)) / inputs.size)) }
            report(0f)
            try {
                when {
                    kind == ConvertKind.PDF && target.isImage -> {
                        val dir = File(outDir, freeName(base(input.name), dir = true)).apply { mkdirs() }
                        try {
                            PdfConverter.toImages(input.file, dir, base(input.name), target, options.quality, active) { report(it) }
                        } catch (e: Throwable) {
                            dir.deleteRecursively(); throw e
                        }
                        created += dir
                    }
                    kind == ConvertKind.TEXT -> {
                        val out = File(outDir, freeName(base(input.name) + ".pdf"))
                        PdfConverter.textToPdf(input.file, out, active) { report(it) }
                        created += out
                    }
                    target.isImage -> {
                        val out = File(outDir, freeName(base(input.name) + "." + target.extension))
                        ImageConverter.convert(input.file, out, target, options.quality)
                        created += out
                    }
                    target.isAudio -> {
                        val out = File(outDir, freeName(base(input.name) + "." + target.extension))
                        try {
                            AudioConverter.convert(input.file, out, target, options.bitrateKbps, active) { report(it) }
                        } catch (e: AudioConverter.NoAudioException) {
                            throw e
                        } catch (e: Exception) {
                            // Formats Android cannot read (WMA, WMV, MPG, OGV, ...): FFmpeg decodes to WAV first.
                            if (!FFmpeg.available(context)) throw e
                            out.delete()
                            val wav = File(context.cacheDir, "audio-" + System.nanoTime() + ".wav")
                            try {
                                VideoConverter.extractWav(context, input.file, wav) { f -> report(f?.times(0.5f)) }
                                AudioConverter.convert(wav, out, target, options.bitrateKbps, active) { f -> report(f?.let { 0.5f + it * 0.5f }) }
                            } finally {
                                wav.delete()
                            }
                        }
                        created += out
                    }
                    target.isVideo -> {
                        val out = File(outDir, freeName(base(input.name) + "." + target.extension))
                        VideoConverter.convert(context, input.file, out, target, options) { report(it) }
                        created += out
                    }
                    kind == ConvertKind.OFFICE -> {
                        val out = File(outDir, freeName(base(input.name) + ".pdf"))
                        OfficeConverter.toPdf(context, input.file, out, active) { report(it) }
                        created += out
                    }
                    kind == ConvertKind.PDF && target == ConvertTarget.DOCX -> {
                        val out = File(outDir, freeName(base(input.name) + ".docx"))
                        OfficeConverter.pdfToDocx(context, input.file, out, active) { report(it) }
                        created += out
                    }
                    kind == ConvertKind.PDF && target == ConvertTarget.PPTX -> {
                        val out = File(outDir, freeName(base(input.name) + ".pptx"))
                        OfficeConverter.pdfToPptx(input.file, out, active) { report(it) }
                        created += out
                    }
                    else -> error("unsupported $kind → $target")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed += input.name to (e.message ?: e.javaClass.simpleName)
            }
            report(1f)
        }
        return Result(created, failed)
    }
}
